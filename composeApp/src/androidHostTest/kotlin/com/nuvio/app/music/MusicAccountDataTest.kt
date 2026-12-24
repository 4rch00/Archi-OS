package com.nuvio.app.music

import android.app.Application
import com.nuvio.app.music.engine.data.model.Song
import com.nuvio.app.youtube.YouTubeProgress
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Nothing one YouTube account played, saved or was recommended shows up under another. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MusicAccountDataTest {
    private val context get() = RuntimeEnvironment.getApplication()

    private fun song(id: String) = Song(videoId = id, title = "Title $id", artist = "Artist $id", thumbnailUrl = null)

    /** What the account repository does with the stores when the account changes. */
    private fun switchTo(slot: String) {
        MusicAccountData.use(slot)
        MusicLibrary.useSlot(slot)
        MusicListeningStore.useSlot(slot)
        MusicTasteSignals.useSlot(slot)
        MusicSaved.useSlot(slot)
        MusicRecentSearchesStore.useSlot(slot)
    }

    private fun initStores() {
        com.nuvio.app.youtube.YouTubePrefs.initialize(context)
        MusicAccountData.init(context)
        MusicLibrary.init(context)
        MusicListeningStore.init(context)
        MusicTasteSignals.init(context)
        MusicSaved.init(context)
        MusicRecentSearchesStore.init(context)
    }

    @AfterTest
    fun backToTheFirstAccount() {
        initStores()
        switchTo(MusicAccountData.PRIMARY_SLOT)
    }

    @Test
    fun theFirstAccountKeepsThePlainNames() {
        assertEquals("a1", MusicAccountData.firstAccount(listOf("a10", "a2", "a1")))
        assertEquals("", MusicAccountData.slotFor("a1", primary = "a1"))
        assertEquals("a2", MusicAccountData.slotFor("a2", primary = "a1"))
        assertEquals("playlists", MusicAccountData.name("playlists", ""))
        assertEquals("playlists_a2", MusicAccountData.name("playlists", "a2"))
        assertEquals("music_curation.json", MusicAccountData.fileName("music_curation.json", ""))
        assertEquals("music_curation_a2.json", MusicAccountData.fileName("music_curation.json", "a2"))
        assertTrue(MusicStorageMath.isCurationFile("music_curation_a2.json"))
    }

    @Test
    fun switchingThereAndBackMixesNothingAndLosesNothing() {
        initStores()
        MusicLibrary.recordPlayed(song("one"))
        val mine = MusicLibrary.createPlaylist("Mine")
        MusicListeningStore.record(song("one"))
        MusicTasteSignals.addDontRecommendSong(song("bad"))
        MusicSaved.toggleAlbum("album1", "Album", "Artist", null)
        val searches = MusicRecentSearchesStore.entries.value

        switchTo("a2")
        assertTrue(MusicLibrary.recents.value.isEmpty())
        assertTrue(MusicLibrary.playlists.value.isEmpty())
        assertTrue(MusicListeningStore.recentlyPlayed(10).isEmpty())
        assertFalse(MusicSaved.isAlbumSaved("album1"))
        assertTrue(MusicTasteSignals.dontRecommendSongs().isEmpty())
        MusicLibrary.recordPlayed(song("two"))
        MusicListeningStore.record(song("two"))
        MusicLibrary.createPlaylist("Theirs")
        // the device backup still carries the first account's playlists
        assertEquals(listOf(mine.id), MusicLibrary.backupPlaylists().map { it.id })

        switchTo(MusicAccountData.PRIMARY_SLOT)
        assertEquals("one", MusicLibrary.recents.value.first().videoId)
        assertFalse(MusicLibrary.recents.value.any { it.videoId == "two" })
        assertTrue(MusicLibrary.playlists.value.any { it.id == mine.id })
        assertFalse(MusicLibrary.playlists.value.any { it.name == "Theirs" })
        assertEquals(listOf("one"), MusicListeningStore.recentlyPlayed(10).map { it.videoId })
        assertTrue(MusicSaved.isAlbumSaved("album1"))
        assertEquals(searches, MusicRecentSearchesStore.entries.value)

        switchTo("a2")
        assertEquals(listOf("two"), MusicLibrary.recents.value.map { it.videoId })
        assertEquals(listOf("Theirs"), MusicLibrary.playlists.value.map { it.name })
    }

    @Test
    fun workStartedForOneAccountCannotWriteToAnother() {
        initStores()
        switchTo("a3")
        assertNull(MusicLibrary.inSlot(MusicAccountData.PRIMARY_SLOT) { MusicLibrary.addLikedSongs(listOf(song("late"))) })
        assertFalse(MusicLibrary.liked.value.any { it.videoId == "late" })
        assertNotNull(MusicLibrary.inSlot("a3") { MusicLibrary.addLikedSongs(listOf(song("now"))) })
    }

    @Test
    fun theQueueComesBackOnlyForTheAccountThatPlayedIt() {
        initStores()
        val state = MusicPlayer.State(song = song("one"), queue = listOf(song("one"), song("two")), index = 0)
        MusicQueueStore.save(context, state, MusicAccountData.PRIMARY_SLOT)
        switchTo("a4")
        assertNull(MusicQueueStore.restore(context))
        switchTo(MusicAccountData.PRIMARY_SLOT)
        assertEquals(listOf("one", "two"), MusicQueueStore.restore(context)?.songs?.map { it.videoId })
    }

    @Test
    fun watchProgressIsPerAccount() {
        initStores()
        YouTubeProgress.record("youtube:abc", 30_000L, 60_000L)
        assertEquals(50, YouTubeProgress.localPercent("abc"))
        switchTo("a5")
        assertEquals(0, YouTubeProgress.localPercent("abc"))
    }
}
