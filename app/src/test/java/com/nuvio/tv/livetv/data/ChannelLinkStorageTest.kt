package com.nuvio.tv.livetv.data

import com.nuvio.tv.livetv.model.LiveChannel
import java.io.DataOutputStream
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class ChannelLinkStorageTest {
    private val hidden = HiddenEverywhere(listOf(HiddenView(emptySet(), setOf("g"), kept = setOf("fav"))))
    private val url = "https://example.invalid/live/fixture-123.ts"

    @Test fun sequentialCacheReadsModifiedUtfAcrossBufferBoundaries() {
        val file = File.createTempFile("channel-utf", ".bin")
        try {
            val values = listOf("", "a".repeat(65535), "B\u0000\u00e9\u4e2d\ud83d\ude03", url)
            DataOutputStream(file.outputStream().buffered()).use { out ->
                repeat(9) {
                    values.forEach(out::writeUTF)
                    out.writeInt(-123456)
                    out.writeDouble(-12.25)
                    out.writeBoolean(true)
                }
            }
            for (platformDecoder in listOf(false, true)) {
                ChannelCacheInput(file.inputStream()).use { cache ->
                    val input = cache.reader(platformDecoder)
                    repeat(9) {
                        for (value in values) assertEquals(value, input.nextUTF())
                        assertEquals(-123456, input.nextInt())
                        assertEquals(-12.25, input.nextDouble(), 0.0)
                        assertTrue(input.nextBoolean())
                    }
                    assertEquals(file.length(), cache.position())
                }
            }
        } finally { file.delete() }
    }

    @Test fun cachedLinksSurviveReadAheadAndRenumbering() {
        val file = File.createTempFile("channel-cache", ".bin")
        try {
            DataOutputStream(file.outputStream()).use { out ->
                repeat(5000) { out.writeUTF("prefix-" + "a".repeat(55)) }
                out.writeUTF(url)
                out.writeInt(42)
            }
            for (platformDecoder in listOf(false, true)) {
                val cache = ChannelCacheInput(file.inputStream())
                val storage = ChannelLinkStorage(hidden, cache)
                val link = cache.use {
                    val input = cache.reader(platformDecoder)
                    repeat(5000) { input.nextUTF() }
                    val result = storage.store("k", "g", "Group", input.nextUTF())
                    assertEquals(42, input.nextInt())
                    result
                }
                val ch = LiveChannel("k", "s", "Source", "Name", null, null, null, "g", "Group", 1, link)
                assertTrue(ch.compactHttpLink)
                assertEquals(url, ch.copy(number = 2).url)
                assertEquals("replacement", ch.copy(url = "replacement").url)
                val favorite = LiveChannel("fav", "s", "Source", "Name", null, null, null, "g", "Group", 1,
                    storage.store("fav", "g", "Group", url))
                assertFalse(favorite.compactHttpLink)
                assertEquals(url, favorite.url)
                // A hidden link read from the cache exposes the same text, length and hash without
                // materializing it during assembly.
                val linkText = ch.url
                assertEquals(linkText.length, link.length)
                assertEquals(linkText.hashCode(), link.hashCode())
            }
        } finally {
            file.delete()
        }
    }

    @Test fun freshLinksPreserveExceptionsAndRoundTripAcrossPages() {
        val storage = ChannelLinkStorage(hidden, directory = File(System.getProperty("java.io.tmpdir")!!))
        assertSame(url, storage.store("fav", "g", "Group", url))
        assertSame(url, storage.store("shown", "other", "Group", url))
        val short = "http://short"
        assertSame(short, storage.store("hidden", "g", "Group", short))
        val unicode = "https://example.invalid/live/caf\u00e9-123.ts"
        assertSame(unicode, storage.store("k", "g", "Group", unicode))
        val linkList = List(12_000) { storage.store("k", "g", "Group", "$url?id=$it") }
        storage.finish()
        for (index in listOf(0, 9999, 11_999)) {
            val channel = LiveChannel("k", "s", "Source", "Name", null, null, null, "g", "Group", 1, linkList[index])
            assertTrue("hidden link $index stays compact across pages", channel.compactHttpLink)
            assertEquals("$url?id=$index", channel.url)
        }
    }
}
