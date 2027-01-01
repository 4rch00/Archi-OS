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
    fun aProviderThatDoesNotAnswerKeepsItsChannels() {
        fun channel(source: String, name: String) = LiveChannel(
            key = "$source:$name", sourceId = source, sourceName = source, name = name, tvgId = null, tvgName = null, logo = null,
            group = "G", number = 1, url = "http://example.com/$name", headers = emptyMap(), catchup = null, drm = null,
        )
        val before = IptvGuide(channels = listOf(channel("a", "One"), channel("b", "Two"), channel("c", "Three")))
        val now = IptvGuide(channels = listOf(channel("a", "New")), errors = listOf("b: Timed out"))
        fun names(guide: IptvGuide) = guide.channels.map { it.name }

        // "c" has another address by now, so its old channels stay away.
        assertEquals(listOf("New", "Two"), names(now.withSilentSourcesFrom(before, setOf("a", "b"))))
        assertEquals(listOf("New"), names(now.copy(errors = emptyList()).withSilentSourcesFrom(before, setOf("a", "b"))))
    }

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

    @Test
    fun aNewGuideKeepsTheChannelsAndReadsNoListAgain() = runBlocking {
        val dir = Files.createTempDirectory("nuvio-iptv-guide-")
        System.setProperty("nuvio.iptv.storageDir", dir.toString())
        suspend fun loaded() = withTimeout(20_000) { while (IptvSession.loading || !IptvSession.hasData) delay(30) }
        fun names() = IptvSession.guide.channels.map { it.name }.toSet()
        fun write(file: java.nio.file.Path, name: String) =
            Files.writeString(file, "#EXTM3U\n#EXTINF:-1 group-title=\"G\",$name\nhttp://example.com/1.m3u8\n")
        try {
            val file = dir.resolve("one.m3u").also { write(it, "Mine") }
            val gone = dir.resolve("gone.m3u")
            val a = IptvSource("own", "Own", file.toUri().toString())
            IptvSourceStore.save(listOf(a))
            IptvSession.refresh(listOf(a))
            loaded()
            assertEquals(setOf("Mine"), names())
            assertTrue(IptvSession.states["own"] is IptvSourceState.Read)

            write(file, "Changed")
            IptvSession.invalidate()
            assertEquals(setOf("Mine"), names(), "the channels left the screen")
            // A link that came together with the guide: only that one is read, and its trouble is told.
            val b = IptvSource("new", "New", gone.toUri().toString())
            IptvSourceStore.save(listOf(a, b))
            assertEquals(setOf("Mine"), names(), "the channels left the screen")
            IptvSession.refresh(listOf(a, b))
            withTimeout(20_000) { while (IptvSession.loading) delay(30) }
            assertEquals(setOf("Mine"), names(), "the known list was read again")
            assertTrue(IptvSession.states["new"] is IptvSourceState.Failed)
        } finally {
            IptvSession.invalidate()
            System.clearProperty("nuvio.iptv.storageDir")
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun removingASourceReadsNothingAgain() = runBlocking {
        val dir = Files.createTempDirectory("nuvio-iptv-removed-")
        System.setProperty("nuvio.iptv.storageDir", dir.toString())
        suspend fun loaded() = withTimeout(20_000) { while (IptvSession.loading || !IptvSession.hasData) delay(30) }
        fun names() = IptvSession.guide.channels.map { it.name }.toSet()
        fun list(id: String, name: String): IptvSource {
            val file = dir.resolve("$id.m3u")
            Files.writeString(file, "#EXTM3U\n#EXTINF:-1 group-title=\"G\",$name\nhttp://example.com/$id.m3u8\n")
            return IptvSource(id, id, file.toUri().toString())
        }
        try {
            val a = list("a", "One")
            val b = list("b", "Two")
            val c = list("c", "Three")
            IptvSourceStore.save(listOf(a, b, c))
            IptvSession.invalidate()
            IptvSession.refresh(listOf(a, b, c))
            loaded()
            assertEquals(setOf("One", "Two", "Three"), names())

            // The others would show their new content if they were read again.
            list("a", "One, newer")
            IptvSourceStore.save(listOf(a, c))
            assertEquals(setOf("One", "Three"), names())
            assertTrue(IptvSession.hasData && !IptvSession.loading)
            IptvSession.ensureLoaded(listOf(a, c), Long.MAX_VALUE)
            assertTrue(!IptvSession.loading, "removing a source started a load")

            // Removed while the lists are being read: that load goes on and leaves it out.
            IptvSession.refresh(listOf(a, c))
            IptvSourceStore.save(listOf(a))
            IptvSession.ensureLoaded(listOf(a), Long.MAX_VALUE)
            loaded()
            assertEquals(setOf("One, newer"), names())
        } finally {
            IptvSession.invalidate()
            System.clearProperty("nuvio.iptv.storageDir")
            dir.toFile().deleteRecursively()
        }
    }
}
