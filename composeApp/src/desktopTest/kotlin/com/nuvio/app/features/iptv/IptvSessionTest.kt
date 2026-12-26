package com.nuvio.app.features.iptv

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class IptvSessionTest {
    @Test
    fun freshDataIsReusedWithoutReloading() = runBlocking {
        val dir = Files.createTempDirectory("nuvio-iptv-session-")
        System.setProperty("nuvio.iptv.storageDir", dir.toString())
        try {
            val playlist = dir.resolve("demo.m3u")
            Files.writeString(
                playlist,
                "#EXTM3U\n#EXTINF:-1 group-title=\"News\",Live News\nhttp://example.com/live.m3u8\n",
            )
            val source = IptvSource("demo", "Session test", playlist.toUri().toString())

            IptvSession.invalidate()
            IptvSession.ensureLoaded(listOf(source))
            withTimeout(20_000) {
                while (IptvSession.loading || !IptvSession.hasData) delay(50)
            }
            val loads = IptvSession.loadCount
            assertTrue(IptvSession.guide.channels.any { it.name == "Live News" })

            IptvSession.ensureLoaded(listOf(source))
            delay(500)
            assertEquals(loads, IptvSession.loadCount, "a fresh session was loaded again")
        } finally {
            IptvSession.invalidate()
            System.clearProperty("nuvio.iptv.storageDir")
            Files.list(dir).use { files -> files.forEach(Files::deleteIfExists) }
            Files.deleteIfExists(dir)
        }
    }

    @Test
    fun aNewSourceDoesNotReadTheOthersAgain() = runBlocking {
        val dir = Files.createTempDirectory("nuvio-iptv-partly-")
        System.setProperty("nuvio.iptv.storageDir", dir.toString())
        suspend fun loaded() = withTimeout(20_000) { while (IptvSession.loading || !IptvSession.hasData) delay(30) }
        fun names() = IptvSession.guide.channels.map { it.name }.toSet()
        fun write(file: java.nio.file.Path, name: String) =
            Files.writeString(file, "#EXTM3U\n#EXTINF:-1 group-title=\"G\",$name\nhttp://example.com/${name.length}.m3u8\n")
        try {
            val one = dir.resolve("one.m3u").also { write(it, "One") }
            val two = dir.resolve("two.m3u").also { write(it, "Second") }
            val a = IptvSource("a", "A", one.toUri().toString())
            val b = IptvSource("b", "B", two.toUri().toString())
            IptvSourceStore.save(listOf(a))
            IptvSession.invalidate()
            IptvSession.refresh(listOf(a))
            loaded()
            assertEquals(setOf("One"), names())

            // The first list changes at its address; adding the second must not read it again.
            write(one, "Changed")
            IptvSourceStore.save(listOf(a, b))
            assertEquals(setOf("One"), names(), "the known channels left the screen")
            IptvSession.refresh(listOf(a, b))
            loaded()
            assertEquals(setOf("One", "Second"), names())

            write(two, "Second list, newer")
            IptvSession.refreshSources(listOf(a, b), setOf("a"))
            loaded()
            assertEquals(setOf("Changed", "Second"), names())

            IptvSession.refresh(listOf(a, b))
            loaded()
            assertEquals(setOf("Changed", "Second list, newer"), names())
        } finally {
            IptvSession.invalidate()
            System.clearProperty("nuvio.iptv.storageDir")
            dir.toFile().deleteRecursively()
        }
    }
}
