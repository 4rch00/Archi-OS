package com.nuvio.app.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicMixItStoreTest {
    private class MemoryStorage(var raw: String? = null) : MusicMixItStorage {
        var writes = 0
        override fun read(): String? = raw
        override fun write(raw: String) {
            this.raw = raw
            writes++
        }
    }

    private fun pair(i: Int, durationMs: Long = 8_000L) =
        MusicMixItTransition(fromSongId = "from$i", toSongId = "to$i", durationMs = durationMs)

    @Test
    fun savedTransitionComesBackWithEveryField() {
        val storage = MemoryStorage()
        val saved = MusicMixItTransition(
            fromSongId = "a",
            toSongId = "b",
            outStartMs = 91_250L,
            inStartMs = 4_500L,
            durationMs = 6_000L,
            outEffect = MusicMixItEffect.ECHO,
            inEffect = MusicMixItEffect.HIGH_PASS,
            outFadeStart = 0.3f,
            outFadeEnd = 0.7f,
            inFadeStart = 0.2f,
            inFadeEnd = 0.6f,
            beatMatchMode = MusicMixItBeatMatchMode.MATCH_IN,
            snapToBeat = false,
            bassSwap = false,
            swapFrac = 0.4f,
            beatNudgeMs = -40,
            customSpeedRatio = 1.05f,
            presetName = "Echo Drop",
            outVoiceLevel = 0.5f,
            outBassLevel = 0.25f,
            outInstrumentLevel = 0.75f,
            inVoiceLevel = 0.1f,
            inBassLevel = 0.9f,
            inInstrumentLevel = 0.6f,
        )
        MusicMixItLibrary().also { it.attach(storage) }.save(saved)

        val reopened = MusicMixItLibrary().also { it.attach(storage) }
        assertTrue(reopened.hasMix("a", "b"))
        assertEquals(saved, reopened.get("a", "b"))
    }

    @Test
    fun pairIsKeyedByBothSongsInOrder() {
        val library = MusicMixItLibrary().also { it.attach(MemoryStorage()) }
        library.save(MusicMixItTransition(fromSongId = "a", toSongId = "b"))

        assertTrue(library.hasMix("a", "b"))
        assertFalse(library.hasMix("b", "a"))
        assertFalse(library.hasMix("a", "c"))
        assertNull(library.get("b", "a"))
    }

    @Test
    fun capKeepsTheNewestTwoHundredAndDropsTheOldest() {
        val storage = MemoryStorage()
        val library = MusicMixItLibrary().also { it.attach(storage) }
        for (i in 0 until 205) library.save(pair(i))

        assertEquals(MusicMixItBook.MaxEntries, library.count)
        assertEquals(200, library.count)
        for (i in 0 until 5) assertFalse("pair $i should be gone", library.hasMix("from$i", "to$i"))
        assertTrue(library.hasMix("from5", "to5"))
        assertTrue(library.hasMix("from204", "to204"))

        // what was written holds the same 200
        val reopened = MusicMixItLibrary().also { it.attach(storage) }
        assertEquals(200, reopened.count)
        assertFalse(reopened.hasMix("from4", "to4"))
        assertTrue(reopened.hasMix("from5", "to5"))
    }

    @Test
    fun aLongSavedListIsTrimmedToItsNewestEntriesWhenRead() {
        val raw = MusicMixItBook.encode((0 until 250).map { pair(it) })
        val library = MusicMixItLibrary().also { it.attach(MemoryStorage(raw)) }

        assertEquals(200, library.count)
        assertFalse(library.hasMix("from49", "to49"))
        assertTrue(library.hasMix("from50", "to50"))
        assertTrue(library.hasMix("from249", "to249"))
    }

    @Test
    fun savingAPairAgainReplacesItAndMakesItTheNewest() {
        val library = MusicMixItLibrary(capacity = 2).also { it.attach(MemoryStorage()) }
        library.save(pair(1, durationMs = 4_000L))
        library.save(pair(2))
        library.save(pair(1, durationMs = 12_000L))
        library.save(pair(3))

        // pair 2 was the oldest once pair 1 moved up, so it is the one dropped
        assertFalse(library.hasMix("from2", "to2"))
        assertEquals(12_000L, library.get("from1", "to1")?.durationMs)
        assertTrue(library.hasMix("from3", "to3"))
        assertEquals(2, library.count)
    }

    @Test
    fun removeDeletesThePairAndKeepsTheOthers() {
        val storage = MemoryStorage()
        val library = MusicMixItLibrary().also { it.attach(storage) }
        library.save(pair(1))
        library.save(pair(2))

        assertTrue(library.remove("from1", "to1"))
        assertFalse(library.remove("from1", "to1"))
        assertFalse(library.hasMix("from1", "to1"))
        assertTrue(library.hasMix("from2", "to2"))
        assertEquals(1, MusicMixItLibrary().also { it.attach(storage) }.count)
    }

    @Test
    fun revisionCountsUpOnEveryChangeButNotOnReads() {
        val library = MusicMixItLibrary().also { it.attach(MemoryStorage()) }
        val start = library.revision.value

        library.save(pair(1))
        assertEquals(start + 1, library.revision.value)
        library.hasMix("from1", "to1")
        library.get("from1", "to1")
        assertEquals(start + 1, library.revision.value)
        library.remove("from1", "to1")
        assertEquals(start + 2, library.revision.value)
        // removing what is not there changes nothing
        library.remove("from1", "to1")
        assertEquals(start + 2, library.revision.value)
    }

    @Test
    fun involvesFindsASongOnEitherSideOfAMix() {
        val library = MusicMixItLibrary().also { it.attach(MemoryStorage()) }
        library.save(MusicMixItTransition(fromSongId = "a", toSongId = "b"))

        assertTrue(library.involves("a"))
        assertTrue(library.involves("b"))
        assertFalse(library.involves("c"))
        library.remove("a", "b")
        assertFalse(library.involves("a"))
    }

    @Test
    fun blankSongIdsAreNotSaved() {
        val library = MusicMixItLibrary().also { it.attach(MemoryStorage()) }
        library.save(MusicMixItTransition(fromSongId = "", toSongId = "b"))
        library.save(MusicMixItTransition(fromSongId = "a", toSongId = " "))
        library.save(MusicMixItTransition(fromSongId = "a", toSongId = ""))

        assertEquals(0, library.count)
        assertFalse(library.hasMix("", "b"))
        assertFalse(library.hasMix("a", ""))
    }

    @Test
    fun dataSavedByAnOlderBuildStillLoadsWithDefaultsForMissingFields() {
        // the first version of the list was a bare array whose rows had only a few fields
        val raw = """[{"from":"a","to":"b","outStartMs":30000,"outEffect":"ECHO"}]"""
        val library = MusicMixItLibrary().also { it.attach(MemoryStorage(raw)) }

        val loaded = library.get("a", "b")
        assertNotNull(loaded)
        assertEquals(30_000L, loaded!!.outStartMs)
        assertEquals(MusicMixItEffect.ECHO, loaded.outEffect)
        assertEquals(MusicMixItTransition("a", "b").inEffect, loaded.inEffect)
        assertEquals(MusicMixItLimits.DefaultDurationMs, loaded.durationMs)
        assertEquals(MusicMixItBeatMatchMode.AUTO, loaded.beatMatchMode)
        assertTrue(loaded.bassSwap)
        assertEquals(1f, loaded.outVoiceLevel, 0f)
        assertNull(loaded.presetName)
    }

    @Test
    fun valuesOutOfRangeOrUnknownAreBroughtBackIntoRange() {
        val raw = """
            [{"from":"a","to":"b","durationMs":999999999,"swapFrac":5,"outEffect":"WOBBLE",
              "beatMatchMode":"SIDEWAYS","beatNudgeMs":9000,"outVoiceLevel":-3,"outStartMs":-5}]
        """.trimIndent()
        val loaded = MusicMixItLibrary().also { it.attach(MemoryStorage(raw)) }.get("a", "b")

        assertNotNull(loaded)
        assertEquals(MusicMixItLimits.MaxDurationMs, loaded!!.durationMs)
        assertEquals(0.95f, loaded.swapFrac, 0f)
        assertEquals(MusicMixItEffect.CROSSFADE, loaded.outEffect)
        assertEquals(MusicMixItBeatMatchMode.AUTO, loaded.beatMatchMode)
        assertEquals(MusicMixItLimits.MaxNudgeMs, loaded.beatNudgeMs)
        assertEquals(0f, loaded.outVoiceLevel, 0f)
        assertEquals(0L, loaded.outStartMs)
    }

    @Test
    fun unreadableDataGivesAnEmptyListAndRowsWithoutAPairAreSkipped() {
        assertTrue(MusicMixItBook.decode(null).isEmpty())
        assertTrue(MusicMixItBook.decode("").isEmpty())
        assertTrue(MusicMixItBook.decode("not json at all").isEmpty())
        assertTrue(MusicMixItBook.decode("""{"v":1}""").isEmpty())
        assertTrue(MusicMixItBook.decode("42").isEmpty())

        val mixed = MusicMixItBook.decode(
            """{"v":1,"items":[{"to":"b"},{"from":"a"},"junk",{"from":"a","to":"b"}]}"""
        )
        assertEquals(1, mixed.size)
        assertEquals("a", mixed.single().fromSongId)
    }

    @Test
    fun aStorageThatCannotBeReadStartsEmptyAndStillAcceptsSaves() {
        val broken = object : MusicMixItStorage {
            override fun read(): String? = throw IllegalStateException("disk")
            override fun write(raw: String) = throw IllegalStateException("disk")
        }
        val library = MusicMixItLibrary().also { it.attach(broken) }
        assertEquals(0, library.count)

        library.save(pair(1))
        assertTrue(library.hasMix("from1", "to1"))
    }
}
