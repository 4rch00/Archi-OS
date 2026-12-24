package com.nuvio.app.music

import com.nuvio.app.music.engine.data.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MusicLikedReviewTest {
    private fun stored(id: String) = StoredSong(videoId = id, title = "Title $id", artist = "Artist $id")
    private fun match(id: String, suspect: Boolean) = MusicImportMatches.Imported("asked $id", "someone", id, suspect)
    private fun playlist(id: String, vararg songs: String) = MusicLikedReview.FedPlaylist(id, "List $id", songs.toList())
    private fun ids(group: LikesToReview) = group.songs.map { it.song.videoId }

    @Test
    fun wrongMatchesComeFirstAndPlaylistsFromTheShortest() {
        val sources = MusicLikedReview.Sources(
            listOf(match("w", true), match("ok", false)),
            listOf(playlist("big", "a", "b", "c", "ok"), playlist("small", "b", "w"))
        )
        val groups = MusicLikedReview.groups(listOf("a", "b", "c", "ok", "w", "mine").map(::stored), sources, emptySet())
        assertEquals(listOf(null, "List small", "List big"), groups.map { it.playlist })
        assertEquals(listOf(listOf("w"), listOf("b"), listOf("a", "c")), groups.map(::ids))
        assertEquals("asked w" to "someone", groups[0].songs[0].asked)
        assertNull(groups[1].songs[0].asked)
    }

    @Test
    fun keptSongsAndSongsNoLongerLikedAreLeftOut() {
        val sources = MusicLikedReview.Sources(listOf(match("w", true)), listOf(playlist("p", "a", "gone")))
        assertTrue(MusicLikedReview.groups(listOf(stored("a"), stored("w")), sources, setOf("a", "w")).isEmpty())
        assertEquals(listOf("a"), ids(MusicLikedReview.groups(listOf(stored("a")), sources, emptySet()).single()))
    }

    @Test
    fun aSongThatIsRightForOneTrackIsNotAWrongMatch() {
        val sources = MusicLikedReview.Sources(listOf(match("x", true), match("x", false)), emptyList())
        assertTrue(MusicLikedReview.groups(listOf(stored("x")), sources, emptySet()).isEmpty())
    }

    @Test
    fun undoPutsEverySongBackInItsPlace() {
        val all = listOf("a", "b", "c", "d", "e").map(::stored)
        val removed = all.withIndex().filter { it.value.videoId in setOf("a", "c", "e") }
        val left = all.filterNot { song -> removed.any { it.value.videoId == song.videoId } }
        assertEquals(all, MusicLibrary.withRestored(left, removed))
        assertEquals(all, MusicLibrary.withRestored(all, removed))
    }

    @Test
    fun aStoredMatchOfAnotherArtistIsSuspectUnlessPickedByHand() {
        val file = File.createTempFile("matches", ".json").also { it.delete() }
        val matches = MusicImportMatches.forFile(file)
        fun song(id: String, artist: String) = Song(videoId = id, title = "Attention", artist = artist, thumbnailUrl = null)
        matches.remember("Attention", "Charlie Puth", 211.0, song("bad", "Nick Rashad Burroughs"))
        matches.remember("Attention", "Newjeans", 180.0, song("good", "NewJeans"))
        matches.pin("Attention", "Joji", null, song("picked", "Somebody Else"))
        assertEquals(mapOf("bad" to true, "good" to false, "picked" to false), matches.imported().associate { it.videoId to it.suspect })
        assertNull(matches.remembered("Attention", "Charlie Puth", 211.0))
        file.delete()
    }

    @Test
    fun aLinkImportTakesTheRightSongOrNone() {
        fun song(id: String, title: String, artist: String) = Song(videoId = id, title = title, artist = artist, thumbnailUrl = null)
        val other = song("x", "Get Back (ASAP)", "Alexandra Stan")
        val right = song("y", "Get Back", "Mario")
        assertEquals("y", MusicImportMatcher.bestByName("Get Back", "Mario", listOf(other, right))?.videoId)
        assertNull(MusicImportMatcher.bestByName("Get Back", "Mario", listOf(other)))
        val romaji = song("z", "Yoru ni Kakeru", "YOASOBI")
        assertEquals("z", MusicImportMatcher.bestByName("夜に駆ける", "YOASOBI", listOf(romaji))?.videoId)
    }
}
