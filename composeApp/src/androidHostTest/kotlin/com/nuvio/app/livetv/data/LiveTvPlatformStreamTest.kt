package com.nuvio.app.livetv.data

import com.nuvio.app.livetv.platform.LiveTvPlatform
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LiveTvPlatformStreamTest {
    @Test
    fun `append and replace file helpers keep streamed downloads intact`() {
        val dir = File(System.getProperty("java.io.tmpdir"), "nuvio-livetv-stream-" + System.nanoTime())
        dir.mkdirs()
        try {
            val path = File(dir, "list.m3u").absolutePath
            val first = "#EXTM3U\n#EXTINF:-1,A\nhttp://a/1.ts\n".encodeToByteArray()
            val second = "#EXTINF:-1,B\nhttp://a/2.ts\n".encodeToByteArray()
            assertTrue(LiveTvPlatform.appendBytesFile(path, first, 0, first.size))
            assertTrue(LiveTvPlatform.appendBytesFile(path, second, 0, second.size))
            val out = File(dir, "out.m3u").absolutePath
            assertTrue(LiveTvPlatform.replaceFile(path, out))
            assertFalse(File(path).exists())
            assertEquals((first + second).decodeToString(), File(out).readText())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `a download is zipped as it comes in, and one that is zipped already stays as it is`() {
        val dir = File(System.getProperty("java.io.tmpdir"), "nuvio-livetv-download-" + System.nanoTime())
        dir.mkdirs()
        try {
            val text = ("#EXTM3U\n" + "#EXTINF:-1,A\nhttp://a/1.ts\n".repeat(9_000)).encodeToByteArray()
            fun save(name: String, bytes: ByteArray, part: Int): String {
                val path = File(dir, name).absolutePath
                openDownloadFile(path).use { to -> bytes.asList().chunked(part).forEach { to.write(it.toByteArray(), it.size) } }
                return path
            }
            val once = save("a", text, 1_000)
            assertTrue(File(once).length() < text.size / 5)
            val again = save("b", File(once).readBytes(), 1)
            assertEquals(File(once).length(), File(again).length())
            assertTrue(sameUnzipped(once, again))
            assertFalse(sameUnzipped(once, save("c", text.copyOf(text.size - 1), 4_096)))
            assertEquals("#EXTM3U", unzippedPrefix(again, 7)?.decodeToString())
        } finally {
            dir.deleteRecursively()
        }
    }
}
