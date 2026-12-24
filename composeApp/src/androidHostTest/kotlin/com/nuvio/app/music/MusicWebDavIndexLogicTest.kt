package com.nuvio.app.music

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class MusicWebDavIndexLogicTest {
    private val root = "https://dav.example.com/music/"

    private fun dir(path: String) = WebDavEntry(
        name = path.trimEnd('/').substringAfterLast('/'),
        url = root + path.trimEnd('/') + "/",
        isDirectory = true,
    )

    private fun file(path: String, size: Long = 1_000L) = WebDavEntry(
        name = path.substringAfterLast('/'),
        url = root + path,
        isDirectory = false,
        size = size,
    )

    /** A server that answers from a map of folder URL to children, and remembers what it was asked. */
    private class FakeServer(private val folders: Map<String, List<WebDavEntry>>) {
        val listed = mutableListOf<String>()

        suspend fun list(url: String): List<WebDavEntry> {
            listed += url
            return folders[url] ?: throw IllegalStateException("HTTP 404")
        }
    }

    private fun folderUrl(path: String) = if (path.isEmpty()) root else root + path.trimEnd('/') + "/"

    private fun walk(
        server: FakeServer,
        maxDepth: Int = MusicWebDavIndexLogic.MaxDepth,
        maxEntries: Int = MusicWebDavIndexLogic.MaxEntries,
        maxFolders: Int = MusicWebDavIndexLogic.MaxFolders,
        onProgress: (List<WebDavIndexEntry>) -> Unit = {},
    ): WebDavWalkResult = runBlocking {
        MusicWebDavIndexLogic.walk(
            rootUrl = root,
            list = { server.list(it) },
            maxDepth = maxDepth,
            maxEntries = maxEntries,
            maxFolders = maxFolders,
            onProgress = onProgress,
        )
    }

    // ---- walking ----

    @Test
    fun walkCollectsAudioFilesWithTheirFolders() {
        val server = FakeServer(
            mapOf(
                folderUrl("") to listOf(dir("Daft Punk"), file("loose.mp3"), file("cover.jpg"), file("notes.txt")),
                folderUrl("Daft Punk") to listOf(dir("Daft Punk/Discovery"), file("Daft Punk/intro.flac")),
                folderUrl("Daft Punk/Discovery") to listOf(file("Daft Punk/Discovery/One More Time.m4a".replace(" ", "%20"))),
            )
        )
        val result = walk(server)
        assertFalse(result.truncated)
        assertEquals(3, result.entries.size)
        val byName = result.entries.associateBy { it.name }
        assertEquals("", byName.getValue("loose.mp3").folder)
        assertEquals("Daft Punk", byName.getValue("intro.flac").folder)
        assertEquals("Daft Punk/Discovery", byName.getValue("One More Time.m4a").folder)
    }

    @Test
    fun walkIsBreadthFirstSoShallowFilesComeFirst() {
        val server = FakeServer(
            mapOf(
                folderUrl("") to listOf(dir("a"), file("top.mp3")),
                folderUrl("a") to listOf(dir("a/b"), file("a/mid.mp3")),
                folderUrl("a/b") to listOf(file("a/b/deep.mp3")),
            )
        )
        assertEquals(listOf("top.mp3", "mid.mp3", "deep.mp3"), walk(server).entries.map { it.name })
    }

    @Test
    fun walkReadsFiveLevelsAndNoMore() {
        val server = FakeServer(
            mapOf(
                folderUrl("") to listOf(dir("a"), file("l1.mp3")),
                folderUrl("a") to listOf(dir("a/b"), file("a/l2.mp3")),
                folderUrl("a/b") to listOf(dir("a/b/c"), file("a/b/l3.mp3")),
                folderUrl("a/b/c") to listOf(dir("a/b/c/d"), file("a/b/c/l4.mp3")),
                folderUrl("a/b/c/d") to listOf(dir("a/b/c/d/e"), file("a/b/c/d/l5.mp3")),
                folderUrl("a/b/c/d/e") to listOf(file("a/b/c/d/e/l6.mp3")),
            )
        )
        val result = walk(server)
        assertEquals(listOf("l1.mp3", "l2.mp3", "l3.mp3", "l4.mp3", "l5.mp3"), result.entries.map { it.name })
        assertFalse(server.listed.contains(folderUrl("a/b/c/d/e")))
        assertEquals(5, result.foldersListed)
        assertTrue(result.truncated)
    }

    @Test
    fun walkStopsAtTheEntryLimit() {
        val files = (1..10).map { file("song$it.mp3") }
        val result = walk(FakeServer(mapOf(folderUrl("") to files)), maxEntries = 4)
        assertEquals(4, result.entries.size)
        assertEquals(listOf("song1.mp3", "song2.mp3", "song3.mp3", "song4.mp3"), result.entries.map { it.name })
        assertTrue(result.truncated)
    }

    @Test
    fun walkDoesNotCallItTruncatedWhenTheLimitIsExactlyMet() {
        val files = (1..4).map { file("song$it.mp3") }
        val result = walk(FakeServer(mapOf(folderUrl("") to files)), maxEntries = 4)
        assertEquals(4, result.entries.size)
        assertFalse(result.truncated)
    }

    @Test
    fun walkStopsAtTheFolderLimit() {
        val folders = (1..10).map { dir("f$it") }
        val map = mutableMapOf(folderUrl("") to folders)
        (1..10).forEach { map[folderUrl("f$it")] = listOf(file("f$it/s.mp3")) }
        val server = FakeServer(map)
        val result = walk(server, maxFolders = 3)
        assertEquals(3, server.listed.size)
        assertEquals(2, result.entries.size)
        assertTrue(result.truncated)
    }

    @Test
    fun walkSkipsAFolderThatFailsButKeepsGoing() {
        val server = FakeServer(
            mapOf(
                folderUrl("") to listOf(dir("broken"), dir("fine")),
                folderUrl("fine") to listOf(file("fine/ok.mp3")),
            )
        )
        val result = walk(server)
        assertEquals(listOf("ok.mp3"), result.entries.map { it.name })
        assertEquals(1, result.foldersSkipped)
    }

    @Test
    fun walkFailsWhenTheRootCannotBeListed() {
        try {
            walk(FakeServer(emptyMap()))
            fail("A missing root must fail the walk")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message.orEmpty().contains("404"))
        }
    }

    @Test
    fun walkSkipsHiddenFoldersHiddenFilesAndLoops() {
        val server = FakeServer(
            mapOf(
                folderUrl("") to listOf(
                    dir(".thumbnails"),
                    dir("@eaDir"),
                    dir("#recycle"),
                    file("._junk.mp3"),
                    dir("loop"),
                    file("real.mp3"),
                ),
                // A folder that lists the root again must not send the walk round in circles.
                folderUrl("loop") to listOf(
                    WebDavEntry(name = "music", url = root, isDirectory = true),
                    file("loop/in.mp3"),
                ),
                folderUrl(".thumbnails") to listOf(file(".thumbnails/x.mp3")),
            )
        )
        val result = walk(server)
        assertEquals(listOf("real.mp3", "in.mp3"), result.entries.map { it.name })
        assertEquals(listOf(folderUrl(""), folderUrl("loop")), server.listed)
    }

    @Test
    fun walkReportsProgressInBatches() {
        val files = (1..600).map { file("song$it.mp3") }
        val sizes = mutableListOf<Int>()
        walk(FakeServer(mapOf(folderUrl("") to files)), onProgress = { sizes += it.size })
        assertTrue(sizes.isNotEmpty())
        assertEquals(600, sizes.last())
    }

    // ---- paths ----

    @Test
    fun relativePathDecodesSegmentsAndKeepsPlusSigns() {
        assertEquals(
            "AC DC/Back in Black/01 - Hells Bells.mp3",
            MusicWebDavIndexLogic.relativePath(root, root + "AC%20DC/Back%20in%20Black/01%20-%20Hells%20Bells.mp3")
        )
        assertEquals("C++/song.mp3", MusicWebDavIndexLogic.relativePath(root, root + "C++/song.mp3"))
        assertEquals("", MusicWebDavIndexLogic.relativePath(root, root))
    }

    @Test
    fun relativePathSurvivesARootWrittenWithSpaces() {
        assertEquals(
            "a/b.mp3",
            MusicWebDavIndexLogic.relativePath(
                "https://dav.example.com/My Music/",
                "https://dav.example.com/My%20Music/a/b.mp3"
            )
        )
    }

    @Test
    fun relativePathFallsBackToTheLastSegmentOutsideTheRoot() {
        assertEquals(
            "b.mp3",
            MusicWebDavIndexLogic.relativePath(root, "https://other.example.com/x/y/b.mp3")
        )
    }

    @Test
    fun relativePathIgnoresMalformedPercentEscapes() {
        assertEquals("100%/s.mp3", MusicWebDavIndexLogic.relativePath(root, root + "100%/s.mp3"))
    }

    @Test
    fun storedUrlsRoundTrip() {
        val inside = root + "A%20B/c.mp3"
        val stored = MusicWebDavIndexLogic.relativeUrl(root, inside)
        assertEquals("A%20B/c.mp3", stored)
        assertEquals(inside, MusicWebDavIndexLogic.absoluteUrl(root, stored))
        val outside = "https://cdn.example.com/c.mp3"
        assertEquals(outside, MusicWebDavIndexLogic.relativeUrl(root, outside))
        assertEquals(outside, MusicWebDavIndexLogic.absoluteUrl(root, outside))
    }

    @Test
    fun entryFromUrlOnlyKeepsVisibleAudio() {
        val entry = MusicWebDavIndexLogic.entryFromUrl(root, root + "Rock/Band/track.OGG", 5L)
        assertNotNull(entry)
        assertEquals("track.OGG", entry!!.name)
        assertEquals("Rock/Band", entry.folder)
        assertEquals(5L, entry.size)
        assertNull(MusicWebDavIndexLogic.entryFromUrl(root, root + "Rock/cover.jpg", 1L))
        assertNull(MusicWebDavIndexLogic.entryFromUrl(root, root + "Rock/.hidden.mp3", 1L))
    }

    // ---- search ----

    private fun indexed(vararg paths: String): List<WebDavIndexEntry> =
        paths.mapNotNull { MusicWebDavIndexLogic.entryFromUrl(root, root + it, 0L) }

    private fun names(results: List<WebDavIndexEntry>) = results.map { it.name }

    @Test
    fun searchRanksExactThenPrefixThenAllWordsThenFolderMatches() {
        val entries = indexed(
            "Daft Punk/Discovery/Aerodynamic.mp3",
            "Mixes/best of one more time live.mp3",
            "Other/One More Time (Radio Edit).mp3",
            "Daft Punk/Discovery/One More Time.mp3",
            "Daft Punk/Discovery/Crescendolls.mp3",
        )
        assertEquals(
            listOf(
                "One More Time.mp3",
                "One More Time (Radio Edit).mp3",
                "best of one more time live.mp3",
            ),
            names(MusicWebDavIndexLogic.search(entries, "one more time", 10))
        )
    }

    @Test
    fun searchMatchesTheFolderToo() {
        val entries = indexed(
            "Daft Punk/Discovery/Aerodynamic.mp3",
            "Daft Punk/Discovery/Crescendolls.mp3",
            "Other/Daft Punk Tribute.mp3",
        )
        // A name that has every word comes before files that only match through their folders.
        assertEquals(
            listOf("Daft Punk Tribute.mp3", "Aerodynamic.mp3", "Crescendolls.mp3"),
            names(MusicWebDavIndexLogic.search(entries, "daft punk", 10))
        )
        // Words may be split between the name and its folders.
        assertEquals(
            listOf("Aerodynamic.mp3"),
            names(MusicWebDavIndexLogic.search(entries, "discovery aero", 10))
        )
    }

    @Test
    fun searchIgnoresCaseAccentsAndUnderscores() {
        val entries = indexed("Música/Beyoncé_Halo.mp3", "x/other.mp3")
        assertEquals(listOf("Beyoncé_Halo.mp3"), names(MusicWebDavIndexLogic.search(entries, "BEYONCE halo", 10)))
        assertEquals(listOf("Beyoncé_Halo.mp3"), names(MusicWebDavIndexLogic.search(entries, "musica", 10)))
    }

    @Test
    fun searchKeepsIndexOrderForEqualRanksAndHonorsTheLimit() {
        val entries = indexed("a/love 1.mp3", "b/love 2.mp3", "c/love 3.mp3")
        assertEquals(
            listOf("love 1.mp3", "love 2.mp3"),
            names(MusicWebDavIndexLogic.search(entries, "love", 2))
        )
    }

    @Test
    fun searchWithNothingToMatchReturnsNothing() {
        val entries = indexed("a/love.mp3")
        assertTrue(MusicWebDavIndexLogic.search(entries, "   ", 10).isEmpty())
        assertTrue(MusicWebDavIndexLogic.search(entries, "hate", 10).isEmpty())
        assertTrue(MusicWebDavIndexLogic.search(entries, "love", 0).isEmpty())
    }

    // ---- freshness, keys, songs ----

    @Test
    fun anIndexIsStaleAfterADayOrWithoutATime() {
        val day = MusicWebDavIndexLogic.StaleAfterMs
        assertTrue(MusicWebDavIndexLogic.isStale(0L, 10 * day))
        assertFalse(MusicWebDavIndexLogic.isStale(10 * day, 10 * day + day - 1))
        assertTrue(MusicWebDavIndexLogic.isStale(10 * day, 10 * day + day))
        // A saved time in the future cannot be trusted.
        assertTrue(MusicWebDavIndexLogic.isStale(11 * day, 10 * day))
    }

    @Test
    fun theIndexKeyNamesTheServerAndUserOnly() {
        assertEquals(
            "https://dav.example.com/music|sam",
            MusicWebDavIndexLogic.indexKey(" https://dav.example.com/music/ ", " sam ")
        )
    }

    @Test
    fun aSearchResultPlaysLikeAFileFromTheBrowser() {
        val entry = MusicWebDavIndexLogic.entryFromUrl(root, root + "Artist/Album/01%20Song.mp3", 9L)!!
        val song = MusicWebDavIndexLogic.songOf(entry)
        assertEquals("webdav:${entry.url}", song.videoId)
        assertEquals(entry.url, song.localUri)
        assertEquals("01 Song", song.title)
        assertEquals("Artist · Album", song.artist)
        val atRoot = MusicWebDavIndexLogic.songOf(MusicWebDavIndexLogic.entryFromUrl(root, root + "x.mp3", 0L)!!)
        assertEquals("WebDAV", atRoot.artist)
    }

    @Test
    fun audioExtensionsMatchTheBrowser() {
        assertTrue(MusicWebDavIndexLogic.isAudioName("a.FLAC"))
        assertTrue(MusicWebDavIndexLogic.isAudioName("a.b.m4a"))
        assertFalse(MusicWebDavIndexLogic.isAudioName("a.jpg"))
        assertFalse(MusicWebDavIndexLogic.isAudioName("mp3"))
    }
}
