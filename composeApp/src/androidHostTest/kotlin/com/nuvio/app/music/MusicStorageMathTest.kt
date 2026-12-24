package com.nuvio.app.music

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MusicStorageMathTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun file(parent: File, name: String, bytes: Int, modified: Long? = null): File {
        parent.mkdirs()
        val target = File(parent, name)
        target.writeBytes(ByteArray(bytes))
        if (modified != null) target.setLastModified(modified)
        return target
    }

    @Test
    fun streamedAudioIsWhatTheFolderHoldsBeyondTheDownloads() {
        assertEquals(300L, MusicStorageMath.streamCacheBytes(1_000L, 700L))
        assertEquals(0L, MusicStorageMath.streamCacheBytes(500L, 700L))
        assertEquals(1_000L, MusicStorageMath.streamCacheBytes(1_000L, -5L))
    }

    @Test
    fun entriesCoverEveryKindInOrder() {
        val entries = MusicStorageMath.entries(
            downloadedBytes = 700L,
            folderBytes = 1_000L,
            others = mapOf(MusicStorageKind.COVERS to 50L, MusicStorageKind.TEMP to -4L)
        )
        assertEquals(MusicStorageKind.entries, entries.map { it.kind })
        assertEquals(700L, entries.first { it.kind == MusicStorageKind.DOWNLOADS }.bytes)
        assertEquals(300L, entries.first { it.kind == MusicStorageKind.STREAM }.bytes)
        assertEquals(50L, entries.first { it.kind == MusicStorageKind.COVERS }.bytes)
        assertEquals(0L, entries.first { it.kind == MusicStorageKind.TEMP }.bytes)
        assertEquals(1_050L, MusicStorageMath.total(entries))
    }

    @Test
    fun downloadsAndStreamedAudioCanNotBeClearedFromThePage() {
        assertFalse(MusicStorageKind.DOWNLOADS.clearable)
        assertFalse(MusicStorageKind.STREAM.clearable)
        assertTrue(MusicStorageKind.entries.filter { it.clearable }.size == MusicStorageKind.entries.size - 2)
    }

    @Test
    fun barSharesSumToOneAndEmptyKindsStayEmpty() {
        val shares = MusicStorageMath.barShares(listOf(600L, 0L, 400L))
        assertEquals(1f, shares.sum(), 0.0001f)
        assertEquals(0f, shares[1], 0f)
        assertTrue(shares[0] > shares[2])
    }

    @Test
    fun aTinySegmentIsStillVisible() {
        val shares = MusicStorageMath.barShares(listOf(1_000_000_000L, 10L))
        assertEquals(1f, shares.sum(), 0.0001f)
        assertTrue(shares[1] >= MusicStorageMath.MIN_VISIBLE_SHARE * 0.9f)
    }

    @Test
    fun barSharesOfNothingAreAllZero() {
        assertEquals(listOf(0f, 0f), MusicStorageMath.barShares(listOf(0L, -3L)))
        assertEquals(emptyList<Float>(), MusicStorageMath.barShares(emptyList()))
    }

    @Test
    fun directoryBytesAddsEveryFileBelow() {
        val root = folder.newFolder("cache")
        file(root, "a", 10)
        file(File(root, "sub/deeper"), "b", 25)
        assertEquals(35L, MusicStorageMath.directoryBytes(root))
        assertEquals(10L, MusicStorageMath.directoryBytes(File(root, "a")))
    }

    @Test
    fun aMissingFolderIsZeroBytes() {
        assertEquals(0L, MusicStorageMath.directoryBytes(File(folder.root, "nope")))
        assertEquals(0L, MusicStorageMath.directoryBytes(null))
        assertEquals(0L, MusicStorageMath.filesBytes(listOf(File(folder.root, "none.json"))))
    }

    @Test
    fun deleteContentsEmptiesTheFolderButKeepsIt() {
        val root = folder.newFolder("analysis")
        file(root, "a", 10)
        file(File(root, "x/y"), "b", 25)
        val freed = MusicStorageMath.deleteContents(root)
        assertEquals(35L, freed)
        assertTrue(root.isDirectory)
        assertEquals(0, root.listFiles().orEmpty().size)
    }

    @Test
    fun deleteContentsCanSpareRecentFiles() {
        val root = folder.newFolder("temp")
        val now = 10_000_000L
        file(root, "old", 40, modified = now - 7_200_000L)
        file(root, "fresh", 60, modified = now - 1_000L)
        val freed = MusicStorageMath.deleteContents(root, olderThanMs = 3_600_000L, now = now)
        assertEquals(40L, freed)
        assertFalse(File(root, "old").exists())
        assertTrue(File(root, "fresh").exists())
    }

    @Test
    fun deleteContentsOfAMissingFolderFreesNothing() {
        assertEquals(0L, MusicStorageMath.deleteContents(File(folder.root, "missing")))
        assertEquals(0L, MusicStorageMath.deleteContents(null))
    }

    @Test
    fun deleteFilesSkipsMissingOnes() {
        val a = file(folder.root, "a.json", 12)
        val freed = MusicStorageMath.deleteFiles(listOf(a, File(folder.root, "b.json")))
        assertEquals(12L, freed)
        assertFalse(a.exists())
    }

    @Test
    fun exportScratchFilesAreRecognizedByName() {
        assertTrue(MusicStorageMath.isTempLeftover("nuvio-export-123.bin"))
        assertTrue(MusicStorageMath.isTempLeftover("music-upload-9.bin"))
        assertFalse(MusicStorageMath.isTempLeftover("image_cache"))
        assertFalse(MusicStorageMath.isTempLeftover("crossmix-analysis"))
    }

    @Test
    fun tempLeftoversListsOnlyScratchFilesInTheCacheFolder() {
        val cache = folder.newFolder("cacheDir")
        val scratch = file(cache, "nuvio-mp3-1.mp3", 5)
        file(cache, "keep.bin", 5)
        file(File(cache, "nuvio-export-dir"), "inner", 5)
        assertEquals(listOf(scratch), MusicStorageMath.tempLeftovers(cache))
        assertEquals(emptyList<File>(), MusicStorageMath.tempLeftovers(null))
    }

    @Test
    fun geminiPicksFilesAreRecognizedByName() {
        assertTrue(MusicStorageMath.isGeminiPicksFile("music_gemini_2.json"))
        assertFalse(MusicStorageMath.isGeminiPicksFile("music_curation.json"))
        assertFalse(MusicStorageMath.isGeminiPicksFile("music_gemini_2.tmp"))
    }
}
