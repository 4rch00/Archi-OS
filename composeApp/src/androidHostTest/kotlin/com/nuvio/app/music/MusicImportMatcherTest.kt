package com.nuvio.app.music

import com.nuvio.app.music.engine.data.model.SearchFilter
import com.nuvio.app.music.engine.data.model.Song
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicImportMatcherTest {
    private fun song(
        id: String,
        title: String,
        artist: String,
        length: String? = null,
        album: String? = null,
        video: Boolean = false,
    ) = Song(videoId = id, title = title, artist = artist, thumbnailUrl = null, durationText = length, albumName = album, isVideo = video)

    private fun wanted(
        title: String,
        artist: String,
        seconds: Double? = null,
        album: String? = null,
        isrc: String? = null,
    ) = MusicImportMatcher.Wanted(title, artist, album, seconds, isrc)

    private fun find(wanted: MusicImportMatcher.Wanted, answers: (String, SearchFilter) -> List<Song>): Pair<Song?, List<Pair<String, SearchFilter>>> {
        val asked = mutableListOf<Pair<String, SearchFilter>>()
        val found = runBlocking {
            MusicImportMatcher.find(wanted) { query, filter ->
                asked += query to filter
                answers(query, filter)
            }
        }
        return found to asked
    }

    @Test
    fun theRightSongIsTakenOnTheFirstSearch() {
        val (found, asked) = find(wanted("Blinding Lights", "The Weeknd", 200.0, "After Hours")) { _, _ ->
            listOf(
                song("a", "Blinding Lights", "The Weeknd", "3:20", "After Hours"),
                song("b", "Blinding Lights (Remix)", "The Weeknd", "3:45", "Single"),
            )
        }
        assertEquals("a", found?.videoId)
        assertEquals(1, asked.size)
    }

    @Test
    fun aLiveTakeIsNotTakenForTheStudioSong() {
        val (found, _) = find(wanted("Yellow", "Coldplay", 267.0)) { _, _ ->
            listOf(song("live", "Yellow (Live)", "Coldplay", "4:30", "Live 2012"))
        }
        assertNull(found)
    }

    @Test
    fun theRecordingOfTheSameLengthWinsOverALongerTake() {
        val (found, _) = find(wanted("Halo", "Beyonce", 261.0)) { _, _ ->
            listOf(
                song("long", "Halo", "Beyonce", "6:10", "Halo"),
                song("same", "Halo", "Beyonce", "4:21", "I Am... Sasha Fierce"),
            )
        }
        assertEquals("same", found?.videoId)
    }

    @Test
    fun aSongOfAnotherArtistWithTheSameTitleIsLeftOut() {
        val (found, _) = find(wanted("Home", "Phillip Phillips", 240.0)) { _, _ ->
            listOf(song("x", "Home", "Edward Sharpe & The Magnetic Zeros", "3:57"))
        }
        assertNull(found)
    }

    @Test
    fun theSameTitleAndLengthByAnotherArtistIsNeverTaken() {
        val (found, _) = find(wanted("Attention", "Charlie Puth", 211.0)) { _, _ ->
            listOf(song("x", "Attention", "Nick Rashad Burroughs", "3:32", "Attention"))
        }
        assertNull(found)
        val (video, _) = find(wanted("Never Enough", "Junoflo", 200.0)) { _, _ ->
            listOf(song("y", "Never Enough", "J Acuña, Rey Roe", "3:20", "Never Enough"))
        }
        assertNull(video)
    }

    @Test
    fun anUnrelatedAnswerToARecordingCodeIsNotTaken() {
        val (found, _) = find(wanted("Addicted", "Zerb", 180.0, isrc = "NLZ542400001")) { query, _ ->
            if (query == "NLZ542400001") listOf(song("x", "NLM", "VERIFYD", "3:01", "NLM")) else emptyList()
        }
        assertNull(found)
    }

    @Test
    fun anotherSongOfTheSameArtistIsNotTaken() {
        val (found, _) = find(wanted("Talk to Me", "Some Singer", 200.0)) { _, _ ->
            listOf(song("x", "Walk With Us", "Some Singer", "3:20", "Album"))
        }
        assertNull(found)
    }

    @Test
    fun artistNamesThatOnlyDifferInSpellingStillMatch() {
        assertTrue(MusicImportMatcher.plausible("Location", "Dave", song("a", "Location", "Santan Dave, Burna Boy")))
        assertTrue(MusicImportMatcher.plausible("No Option", "concepcion", song("b", "No Option", "Con Cepcion")))
        assertTrue(MusicImportMatcher.plausible("Halo", "Beyoncé", song("c", "Halo", "Beyonce")))
        assertTrue(MusicImportMatcher.plausible("夜に駆ける", "ヨアソビ", song("d", "Yoru ni Kakeru", "YOASOBI")))
        assertTrue(!MusicImportMatcher.plausible("Take My Time", "Fraser", song("e", "Take My Time", "DJ.Fresh")))
    }

    @Test
    fun theIsrcSearchRunsWhenTheTitleSearchFindsNothing() {
        val (found, asked) = find(wanted("夜に駆ける", "YOASOBI", 261.0, isrc = "JPPO02001234")) { query, _ ->
            if (query == "JPPO02001234") listOf(song("isrc", "Yoru ni Kakeru", "YOASOBI", "4:21", "THE BOOK")) else emptyList()
        }
        assertEquals("isrc", found?.videoId)
        assertTrue(asked.any { it.first == "JPPO02001234" })
    }

    @Test
    fun aSecondWordingIsTriedBeforeVideos() {
        val (found, asked) = find(wanted("Song For Her (Remastered 2011)", "Some Band", 200.0)) { query, filter ->
            when {
                filter == SearchFilter.SONGS && query.contains("Remastered") -> listOf(song("alt", "Song For Her", "Some Band", "3:20"))
                else -> emptyList()
            }
        }
        assertEquals("alt", found?.videoId)
        assertTrue(asked.none { it.second == SearchFilter.VIDEOS })
    }

    @Test
    fun anUploadIsUsedWhenNoSongMatches() {
        val (found, asked) = find(wanted("Rare Edit", "Small Artist", 180.0)) { _, filter ->
            if (filter == SearchFilter.VIDEOS) listOf(song("vid", "Rare Edit", "Small Artist", "3:00", video = true)) else emptyList()
        }
        assertEquals("vid", found?.videoId)
        assertTrue(asked.any { it.second == SearchFilter.VIDEOS })
    }

    @Test
    fun nothingIsReturnedWhenNothingFits() {
        val (found, _) = find(wanted("Unknown Track", "Nobody", 200.0)) { _, _ ->
            listOf(song("z", "Completely Different", "Somebody Else", "9:59"))
        }
        assertNull(found)
    }

    @Test
    fun artistsAreSplitOnTheUsualSeparators() {
        assertEquals(listOf("A", "B", "C"), MusicImportMatcher.artistsOf("A, B & C"))
        assertEquals(listOf("A", "B"), MusicImportMatcher.artistsOf("A feat. B"))
    }

    @Test
    fun theCleanedTitleDropsReleaseNotes() {
        assertEquals("Song", MusicImportMatcher.cleanTitle("Song (Remastered 2011)"))
        assertEquals("Song", MusicImportMatcher.cleanTitle("Song (feat. Someone)"))
        assertNotNull(MusicImportMatcher.cleanTitle("(Remastered)"))
    }

    @Test
    fun similarityIsSymmetricAndBounded() {
        val a = MusicImportMatcher.similarity("take me home", "home take me")
        val b = MusicImportMatcher.similarity("home take me", "take me home")
        assertEquals(a, b, 1e-9)
        assertTrue(a in 0.0..1.0)
        assertEquals(1.0, MusicImportMatcher.similarity("abc", "abc"), 0.0)
    }
}
