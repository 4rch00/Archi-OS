package com.nuvio.app.features.iptv

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * The loading pill's detail line used to read "63426 channels Â· 263894 titles": a middle dot
 * that had been UTF-8-encoded twice, left over from the port. The text is now a plain "·".
 */
class IptvLoadProgressTextTest {
    private val isolatedStorage: java.nio.file.Path = Files.createTempDirectory("nuvio-iptv-text-")
        .also { System.setProperty("nuvio.iptv.storageDir", it.toString()) }

    init {
        require(Files.isDirectory(isolatedStorage))
        IptvGuideAssignmentStore.clear()
    }

    @Test
    fun theReadyLineUsesASingleMiddleDot() = runBlocking {
        val dir = Files.createTempDirectory("nuvio-iptv-text-")
        try {
            val playlist = dir.resolve("list.m3u")
            Files.writeString(
                playlist,
                """
                #EXTM3U
                #EXTINF:-1 group-title="News",One
                http://example.test/live/1.ts
                #EXTINF:-1 group-title="Movies",A Film
                http://example.test/movie/2.mp4
                """.trimIndent(),
            )
            val progress = mutableListOf<IptvLoadProgress>()
            IptvLoader.load(
                listOf(IptvSource("text", "Text", playlist.toUri().toString())),
                onProgress = { progress += it },
            )
            val ready = progress.last { it.title == "Ready" }
            assertEquals("1 channels", ready.detail)
            // No mojibake anywhere in what the pill displays.
            (progress.map { it.detail } + progress.map { it.title }).forEach { text ->
                assertTrue('\u00C2' !in text, "double-encoded text in: $text")
                assertTrue('\uFFFD' !in text, "replacement character in: $text")
            }
        } finally {
            Files.list(dir).use { files -> files.forEach(Files::deleteIfExists) }
            Files.deleteIfExists(dir)
        }
    }

    /** The per-source line the pill shows while reading ("Name · 1/2"). */
    @Test
    fun theSourceLineUsesASingleMiddleDot() = runBlocking {
        val dir = Files.createTempDirectory("nuvio-iptv-text-")
        try {
            val playlist = dir.resolve("list.m3u")
            Files.writeString(playlist, "#EXTM3U\n#EXTINF:-1 group-title=\"News\",One\nhttp://example.test/1.ts\n")
            val details = mutableListOf<String>()
            IptvLoader.load(
                listOf(IptvSource("text", "My Source", playlist.toUri().toString())),
                onProgress = { details += it.detail },
            )
            val sourceLine = details.first { it.startsWith("My Source") }
            assertEquals("My Source · 1/1", sourceLine)
        } finally {
            Files.list(dir).use { files -> files.forEach(Files::deleteIfExists) }
            Files.deleteIfExists(dir)
        }
    }
}
