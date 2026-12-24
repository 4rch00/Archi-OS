package com.nuvio.app.music

import com.nuvio.app.music.engine.data.model.Song
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicPlaylistDateAddedTest {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private fun stored(id: String, addedAt: Long = 0L) =
        StoredSong(videoId = id, title = "T $id", artist = "A", addedAt = addedAt)

    private fun song(id: String, title: String = "T $id", artist: String = "A", duration: String? = null) =
        Song(videoId = id, title = title, artist = artist, thumbnailUrl = null, durationText = duration)

    private fun entries(vararg songs: Song) = songs.toList().withIndex().toList()

    private fun ids(list: List<IndexedValue<Song>>) = list.map { it.value.videoId }

    // ---------- serialization of old data ----------

    @Test
    fun oldStoredSongWithoutAddedAtStillLoads() {
        val old = """{"videoId":"v1","title":"One","artist":"Ann","thumbnailUrl":null}"""
        val song = json.decodeFromString<StoredSong>(old)
        assertEquals("v1", song.videoId)
        assertEquals(0L, song.addedAt)
    }

    @Test
    fun oldPlaylistJsonWithoutAddedAtStillLoads() {
        val old = """[{"id":"p","name":"Mix","createdAt":1000,"songs":[{"videoId":"a","title":"A","artist":"X"}]}]"""
        val playlists = json.decodeFromString<List<StoredPlaylist>>(old)
        assertEquals(1, playlists.size)
        assertEquals(0L, playlists[0].songs[0].addedAt)
        assertEquals(1000L, playlists[0].createdAt)
    }

    @Test
    fun addedAtSurvivesARoundTrip() {
        val saved = StoredPlaylist(id = "p", name = "n", songs = listOf(stored("a", 1234L)))
        val back = json.decodeFromString<StoredPlaylist>(json.encodeToString(saved))
        assertEquals(1234L, back.songs[0].addedAt)
    }

    // ---------- stamping ----------

    @Test
    fun addingASongStampsTheTime() {
        val playlist = StoredPlaylist(id = "p", name = "n", songs = listOf(stored("a", 10L)))
        val next = withSongAdded(playlist, stored("b"), now = 500L)!!
        assertEquals(listOf("a", "b"), next.songs.map { it.videoId })
        assertEquals(10L, next.songs[0].addedAt)
        assertEquals(500L, next.songs[1].addedAt)
    }

    @Test
    fun addingADuplicateChangesNothing() {
        val playlist = StoredPlaylist(id = "p", name = "n", songs = listOf(stored("a", 10L)))
        assertNull(withSongAdded(playlist, stored("a"), now = 500L))
    }

    // ---------- backfill ----------

    @Test
    fun backfillUsesTheCreationTimeForSongsWithoutOne() {
        val playlist = StoredPlaylist(
            id = "p", name = "n", createdAt = 900L,
            songs = listOf(stored("a"), stored("b", 40L))
        )
        val result = backfillAddedAt(listOf(playlist))[0]
        assertEquals(900L, result.songs[0].addedAt)
        assertEquals(40L, result.songs[1].addedAt)
    }

    @Test
    fun backfillLeavesUnknownAtZeroWhenThePlaylistHasNoCreationTime() {
        val playlist = StoredPlaylist(id = "p", name = "n", createdAt = 0L, songs = listOf(stored("a")))
        val result = backfillAddedAt(listOf(playlist))
        assertEquals(0L, result[0].songs[0].addedAt)
    }

    @Test
    fun backfillIsIdempotentAndReturnsTheSameListWhenDone() {
        val playlists = listOf(StoredPlaylist(id = "p", name = "n", createdAt = 900L, songs = listOf(stored("a"))))
        val once = backfillAddedAt(playlists)
        val twice = backfillAddedAt(once)
        assertSame(once, twice)
        assertEquals(once, twice)
    }

    // ---------- sync keeps times ----------

    @Test
    fun syncKeepsTheTimeOfASongAlreadyHeld() {
        val previous = listOf(StoredPlaylist(id = "p", name = "n", songs = listOf(stored("a", 77L))))
        val incoming = listOf(StoredPlaylist(id = "p", name = "n", songs = listOf(stored("a"), stored("new"))))
        val result = carryAddedAt(previous, incoming)[0]
        assertEquals(77L, result.songs[0].addedAt)
        assertEquals(0L, result.songs[1].addedAt)
    }

    @Test
    fun syncDoesNotOverwriteATimeTheIncomingSongHas() {
        val previous = listOf(StoredPlaylist(id = "p", name = "n", songs = listOf(stored("a", 77L))))
        val incoming = listOf(StoredPlaylist(id = "p", name = "n", songs = listOf(stored("a", 99L))))
        assertEquals(99L, carryAddedAt(previous, incoming)[0].songs[0].addedAt)
    }

    @Test
    fun addedAtMapSkipsUnknownTimes() {
        val playlist = StoredPlaylist(id = "p", name = "n", songs = listOf(stored("a", 5L), stored("b")))
        assertEquals(mapOf("a" to 5L), playlist.addedAtByVideoId())
    }

    // ---------- sorting ----------

    @Test
    fun dateAddedIsNewestFirst() {
        val list = entries(song("a"), song("b"), song("c"))
        val times = mapOf("a" to 100L, "b" to 300L, "c" to 200L)
        assertEquals(listOf("b", "c", "a"), ids(orderDetailSongs(list, DetailSort.DATE_ADDED, times)))
    }

    @Test
    fun dateAddedPutsUnknownTimesLastInPageOrder() {
        val list = entries(song("a"), song("b"), song("c"), song("d"))
        val times = mapOf("b" to 50L, "d" to 10L, "a" to 0L)
        assertEquals(listOf("b", "d", "a", "c"), ids(orderDetailSongs(list, DetailSort.DATE_ADDED, times)))
    }

    @Test
    fun dateAddedTiesTreatLaterPositionAsNewer() {
        val list = entries(song("a"), song("b"), song("c"))
        val times = mapOf("a" to 7L, "b" to 7L, "c" to 7L)
        assertEquals(listOf("c", "b", "a"), ids(orderDetailSongs(list, DetailSort.DATE_ADDED, times)))
    }

    @Test
    fun dateAddedWithoutTimesLeavesTheOrderAlone() {
        val list = entries(song("a"), song("b"))
        assertEquals(listOf("a", "b"), ids(orderDetailSongs(list, DetailSort.DATE_ADDED)))
    }

    @Test
    fun sortingKeepsThePagePositionOfEachSong() {
        val list = entries(song("a"), song("b"), song("c"))
        val sorted = orderDetailSongs(list, DetailSort.DATE_ADDED, mapOf("a" to 1L, "b" to 2L, "c" to 3L))
        assertEquals(listOf(2, 1, 0), sorted.map { it.index })
    }

    @Test
    fun titleArtistAndLongestStillWork() {
        val list = entries(
            song("a", title = "Zed", artist = "Mo", duration = "2:00"),
            song("b", title = "alpha", artist = "Zoe", duration = "4:10"),
            song("c", title = "Mid", artist = "Abe", duration = "3:00")
        )
        assertEquals(listOf("b", "c", "a"), ids(orderDetailSongs(list, DetailSort.TITLE)))
        assertEquals(listOf("c", "a", "b"), ids(orderDetailSongs(list, DetailSort.ARTIST)))
        assertEquals(listOf("b", "c", "a"), ids(orderDetailSongs(list, DetailSort.LONGEST)))
        assertEquals(listOf("a", "b", "c"), ids(orderDetailSongs(list, DetailSort.DEFAULT)))
    }

    // ---------- menu and ids ----------

    @Test
    fun dateAddedIsOfferedOnlyWhenTimesExist() {
        assertTrue(DetailSort.DATE_ADDED in availableDetailSorts(true))
        assertFalse(DetailSort.DATE_ADDED in availableDetailSorts(false))
        assertEquals(4, availableDetailSorts(false).size)
    }

    @Test
    fun localPlaylistIdComesFromTheParameterOrTheBrowseId() {
        assertEquals("abc", localPlaylistIdFor("abc", "PL123"))
        assertEquals("xyz", localPlaylistIdFor(null, "local:playlist:xyz"))
        assertNull(localPlaylistIdFor(null, "PL123"))
        assertNull(localPlaylistIdFor("", "account:playlist:9"))
        assertNull(localPlaylistIdFor(null, "local:playlist:"))
    }
}
