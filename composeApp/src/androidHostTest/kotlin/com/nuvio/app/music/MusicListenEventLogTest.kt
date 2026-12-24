package com.nuvio.app.music

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class MusicListenEventLogTest {
    private lateinit var dir: File
    private lateinit var file: File

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("listen-log-test").toFile()
        file = File(dir, "events.jsonl")
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun openLog(cap: Int = 50) = MusicListenEventLog(file, cap = cap, flushDelayMs = -1L)

    private fun event(n: Int, id: String = "id$n", heard: Long = 1_000L * n) =
        MusicListenEvent(timeMs = 1_700_000_000_000L + n, videoId = id, artist = "Artist $n", title = "Title $n", heardMs = heard)

    private fun lineCount(): Int = file.readLines().count { it.isNotBlank() }

    @Test
    fun aFreshLogIsEmptyAndWritesNothing() {
        val log = openLog()
        assertTrue(log.snapshot().isEmpty())
        log.flushNow()
        assertFalse(file.exists())
    }

    @Test
    fun playsSurviveAReload() {
        val first = openLog()
        first.add(event(1), capMs = 10_000L)
        first.add(event(2), capMs = 10_000L)
        first.flushNow()

        val second = openLog()
        assertEquals(listOf(event(1), event(2)), second.snapshot())
        assertEquals(2, second.size)
    }

    @Test
    fun theFileHoldsOneCompactLinePerPlay() {
        val log = openLog()
        log.add(event(1), capMs = 10_000L)
        log.add(event(2), capMs = 10_000L)
        log.flushNow()
        val lines = file.readLines()
        assertEquals(2, lines.size)
        assertEquals("""[1700000000001,"id1","Artist 1","Title 1",1000]""", lines[0])
    }

    @Test
    fun onlyTheNewestPlaysAreKept() {
        val log = openLog(cap = 3)
        (1..5).forEach { log.add(event(it), capMs = 100_000L) }
        assertEquals(listOf("id3", "id4", "id5"), log.snapshot().map { it.videoId })
        log.flushNow()
        assertEquals(3, lineCount())

        val reloaded = openLog(cap = 3)
        assertEquals(listOf("id3", "id4", "id5"), reloaded.snapshot().map { it.videoId })
    }

    @Test
    fun appendingAfterTheCapIsReachedKeepsTheNewest() {
        val log = openLog(cap = 3)
        (1..3).forEach { log.add(event(it), capMs = 100_000L) }
        log.flushNow()
        log.add(event(4), capMs = 100_000L)
        log.flushNow()
        log.add(event(5), capMs = 100_000L)
        log.flushNow()
        assertEquals(3, lineCount())
        assertEquals(listOf("id3", "id4", "id5"), openLog(cap = 3).snapshot().map { it.videoId })
    }

    @Test
    fun aLogReadWithASmallerCapDropsTheOldest() {
        val big = openLog(cap = 10)
        (1..6).forEach { big.add(event(it), capMs = 100_000L) }
        big.flushNow()
        val small = openLog(cap = 4)
        assertEquals(listOf("id3", "id4", "id5", "id6"), small.snapshot().map { it.videoId })
        small.add(event(7), capMs = 100_000L)
        small.flushNow()
        assertEquals(4, lineCount())
        assertEquals(listOf("id4", "id5", "id6", "id7"), openLog(cap = 4).snapshot().map { it.videoId })
    }

    @Test
    fun timeHeardBeforeThePlayIsCountedBelongsToThatPlay() {
        val log = openLog()
        log.noteHeard("a", 12_000L)
        log.noteHeard("a", 18_000L)
        log.add(MusicListenEvent(1_000L, "a", "A", "T", heardMs = 200_000L), capMs = 200_000L)
        assertEquals(30_000L, log.snapshot().single().heardMs)
    }

    @Test
    fun withNoTimeNotedThePlayIsCreditedWithTheGivenAmount() {
        val log = openLog()
        log.add(MusicListenEvent(1_000L, "a", "A", "T", heardMs = 200_000L), capMs = 200_000L)
        assertEquals(200_000L, log.snapshot().single().heardMs)
        // Never more than the song is long.
        log.add(MusicListenEvent(2_000L, "b", "A", "T", heardMs = 500_000L), capMs = 200_000L)
        assertEquals(200_000L, log.snapshot().last().heardMs)
    }

    @Test
    fun timeAfterThePlayIsCountedGrowsItUpToTheSongLength() {
        val log = openLog()
        log.noteHeard("a", 30_000L)
        log.add(MusicListenEvent(1_000L, "a", "A", "T", heardMs = 100_000L), capMs = 100_000L)
        log.noteHeard("a", 40_000L)
        assertEquals(70_000L, log.snapshot().single().heardMs)
        log.noteHeard("a", 90_000L)
        assertEquals(100_000L, log.snapshot().single().heardMs)
        log.noteHeard("a", 5_000L)
        assertEquals(100_000L, log.snapshot().single().heardMs)
    }

    @Test
    fun timeOnAnotherSongIsNotCreditedToTheOpenPlay() {
        val log = openLog()
        log.add(MusicListenEvent(1_000L, "a", "A", "T", heardMs = 100_000L), capMs = 100_000L)
        log.noteHeard("a", 10_000L)
        log.noteHeard("b", 25_000L)
        assertEquals(100_000L, log.snapshot().single().heardMs)
        log.add(MusicListenEvent(2_000L, "b", "B", "T", heardMs = 300_000L), capMs = 300_000L)
        assertEquals(listOf(100_000L, 25_000L), log.snapshot().map { it.heardMs })
    }

    @Test
    fun theLatestTimeHeardIsWrittenAndReadBack() {
        val first = openLog()
        first.noteHeard("a", 20_000L)
        first.add(MusicListenEvent(1_000L, "a", "A", "T", heardMs = 200_000L), capMs = 200_000L)
        first.flushNow()
        first.noteHeard("a", 50_000L)
        first.add(MusicListenEvent(2_000L, "b", "B", "T", heardMs = 150_000L), capMs = 150_000L)
        first.noteHeard("b", 60_000L)
        first.flushNow()

        val second = openLog()
        assertEquals(listOf(70_000L, 150_000L), second.snapshot().map { it.heardMs })
        assertEquals(listOf("a", "b"), second.snapshot().map { it.videoId })
    }

    @Test
    fun aCorrectionLineReplacesThePlayItBelongsTo() {
        file.writeText(
            """[5,"a","A","T",1000]""" + "\n" +
                """[5,"a","A","T",9000]""" + "\n" +
                """[6,"b","B","T",2000]""" + "\n"
        )
        val log = openLog()
        assertEquals(listOf(9000L, 2000L), log.snapshot().map { it.heardMs })
    }

    @Test
    fun clearingForgetsEverythingAndRemovesTheFile() {
        val log = openLog()
        log.add(event(1), capMs = 100_000L)
        log.flushNow()
        assertTrue(file.exists())
        log.clear()
        assertTrue(log.snapshot().isEmpty())
        assertFalse(file.exists())
        log.flushNow()
        assertFalse(file.exists())
        assertTrue(openLog().snapshot().isEmpty())

        // It keeps working afterwards.
        log.add(event(2), capMs = 100_000L)
        log.flushNow()
        assertEquals(listOf("id2"), openLog().snapshot().map { it.videoId })
    }

    @Test
    fun clearingDropsAPlayThatWasStillOpen() {
        val log = openLog()
        log.add(event(1), capMs = 100_000L)
        log.clear()
        log.noteHeard("id1", 10_000L)
        assertTrue(log.snapshot().isEmpty())
    }

    @Test
    fun aDamagedLineIsSkippedAndTheFileIsCleanedOnTheNextWrite() {
        file.writeText(
            "this is not json\n" +
                """[1,"a","A","T",5]""" + "\n" +
                """[2,"b"]""" + "\n" +
                """[3,"c","C","T",7]""" + "\n"
        )
        val log = openLog()
        assertEquals(listOf("a", "c"), log.snapshot().map { it.videoId })
        log.add(event(9), capMs = 100_000L)
        log.flushNow()
        val lines = file.readLines().filter { it.isNotBlank() }
        assertEquals(3, lines.size)
        assertTrue(lines.all { MusicListenEventLog.decode(it) != null })
        assertEquals(listOf("a", "c", "id9"), openLog().snapshot().map { it.videoId })
    }

    @Test
    fun aHalfWrittenLastLineDoesNotSwallowTheNextPlay() {
        file.writeText("""[1,"a","A","T",5]""" + "\n" + """[2,"b","B","T""")
        val log = openLog()
        assertEquals(listOf("a"), log.snapshot().map { it.videoId })
        log.add(event(3), capMs = 100_000L)
        log.flushNow()
        assertEquals(listOf("a", "id3"), openLog().snapshot().map { it.videoId })
    }

    @Test
    fun awkwardTextRoundTrips() {
        val tricky = MusicListenEvent(
            timeMs = 42L,
            videoId = "x-_9",
            artist = "Sigur Rós \"live\"",
            title = "Line one\nLine two, \\ back [slash] 日本語 🎵",
            heardMs = 1L
        )
        val decoded = MusicListenEventLog.decode(MusicListenEventLog.encode(tricky))
        assertEquals(tricky, decoded)

        val log = openLog()
        log.add(tricky, capMs = 10L)
        log.flushNow()
        assertEquals(tricky, openLog().snapshot().single())
    }

    @Test
    fun veryLongTextIsShortened() {
        val long = MusicListenEvent(1L, "a", "x".repeat(500), "y".repeat(500), 1L)
        val decoded = MusicListenEventLog.decode(MusicListenEventLog.encode(long))
        assertNotNull(decoded)
        assertEquals(80, decoded!!.artist.length)
        assertEquals(120, decoded.title.length)
    }

    @Test
    fun decodingRejectsWhatIsNotAPlay() {
        assertNull(MusicListenEventLog.decode(""))
        assertNull(MusicListenEventLog.decode("{}"))
        assertNull(MusicListenEventLog.decode("[1,2]"))
        assertNull(MusicListenEventLog.decode("""["x","a","A","T",5]"""))
    }

    @Test
    fun theWholeFileIsReplacedAtomicallyOnARewrite() {
        val log = openLog(cap = 2)
        (1..4).forEach { log.add(event(it), capMs = 100_000L) }
        log.flushNow()
        assertFalse(File(dir, "events.jsonl.tmp").exists())
        assertEquals(2, lineCount())
    }
}
