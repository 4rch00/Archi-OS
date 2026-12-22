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
            assertFalse(LiveTvPlatform.streamsDownloadsToDisk)
        } finally {
            dir.deleteRecursively()
        }
    }
}
