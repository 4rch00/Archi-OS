package com.nuvio.tv.music

import android.app.Application
import com.music.bitchord.data.model.ShelfItem
import com.music.bitchord.data.model.Song
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Nothing one YouTube account played, liked, saved or was recommended shows up under another. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, manifest = Config.NONE, sdk = [34])
class MusicAccountDataTest {
    private val context get() = RuntimeEnvironment.getApplication()

    private fun song(id: String) = Song(videoId = id, title = "Title $id", artist = "Artist $id", thumbnailUrl = null)

    /** What the account repository does with the stores when the account changes. */
    private fun switchTo(slot: String) {
        MusicAccountData.use(slot)
        MusicLibrary.useSlot(slot)
        MusicListeningStore.useSlot(slot)
        MusicTasteSignals.useSlot(slot)
        MusicSettings.useSlot(slot)
        MusicSaved.useSlot(slot)
        MusicPins.useSlot(slot)
        MusicSearchHistory.useSlot(slot)
    }

    /** The stores are single objects that keep their first context, so each test starts them over. */
    @Before
    @After
    fun startOver() {
        listOf(
            MusicAccountData, MusicLibrary, MusicListeningStore, MusicTasteSignals, MusicSettings,
            MusicSaved, MusicPins, MusicSearchHistory
        ).forEach { store ->
            listOf("prefs", "store").forEach { name ->
                runCatching { store.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(store, null) }
            }
        }
        MusicAccountData.init(context)
        MusicLibrary.init(context)
        MusicListeningStore.init(context)
        MusicTasteSignals.init(context)
        MusicSettings.init(context)
        MusicSaved.init(context)
        MusicPins.init(context)
        MusicSearchHistory.init(context)
    }

    @Test
    fun `accounts are recognised by any of their names`() {
        val none = { "" }
        val (one, first) = MusicAccountData.register(emptyList(), listOf("name1"), none)
        assertEquals("", first)
        // its address became known later
        val (two, again) = MusicAccountData.register(one, listOf("mail1", "name1"), none)
        assertEquals("", again)
        assertEquals(listOf("mail1", "name1"), two.single().names.toList())
        // the same display name on another address is another account
        val (three, other) = MusicAccountData.register(two, listOf("mail2", "name1"), none)
        assertEquals("mail2", other)
        assertEquals("", MusicAccountData.register(three, listOf("mail1", "renamed"), none).second)
        assertEquals("mail2", MusicAccountData.register(three, listOf("mail2"), none).second)
    }

    @Test
    fun `what another account synced here stays that account's`() {
        val (accounts, slot) = MusicAccountData.register(emptyList(), listOf("me"), plainOwner = { "other" })
        assertEquals("me", slot)
        assertEquals("", accounts.first { "other" in it.names }.slot)
        assertEquals("", MusicAccountData.register(emptyList(), listOf("me"), plainOwner = { "me" }).second)
    }

    @Test
    fun `the first account keeps the plain names`() {
        assertEquals("playlists", MusicAccountData.name("playlists", ""))
        assertEquals("playlists_x", MusicAccountData.name("playlists", "x"))
        assertEquals("feed.json", MusicAccountData.fileName("feed.json", ""))
        assertEquals("feed_x.json", MusicAccountData.fileName("feed.json", "x"))
    }

    @Test
    fun `switching there and back mixes nothing and loses nothing`() {
        val pin = ShelfItem(title = "Pin", subtitle = "", thumbnailUrl = null, videoId = null, browseId = "PIN")
        val state = MusicPlayer.State(song = song("one"), queue = listOf(song("one")), index = 0)
        MusicLibrary.toggleLike(song("one"))
        MusicLibrary.recordPlayed(song("one"))
        val mine = MusicLibrary.createPlaylist("Mine")
        MusicListeningStore.record(song("one"))
        MusicTasteSignals.addDontRecommendSong(song("bad"))
        MusicSettings.setDisliked("bad", true)
        MusicSaved.toggle("MPRE1", "Album", "Artist", null)
        MusicPins.toggle(pin)
        MusicSearchHistory.add("query")
        MusicQueueStore.save(context, state, "")
        MusicFeedCache.save(context, emptyList(), emptyList(), account = true, slot = "")

        switchTo("second")
        assertTrue(MusicLibrary.liked.value.isEmpty())
        assertTrue(MusicLibrary.recents.value.isEmpty())
        assertTrue(MusicLibrary.playlists.value.isEmpty())
        assertTrue(MusicListeningStore.allTracks().isEmpty())
        assertTrue(MusicListeningStore.dayHistory().isEmpty())
        assertTrue(MusicListeningStore.listenEvents().isEmpty())
        assertEquals(0, MusicListeningStore.totalPlays)
        assertTrue(MusicTasteSignals.dontRecommendSongs().isEmpty())
        assertFalse(MusicSettings.isDisliked("bad"))
        assertTrue(MusicSaved.albums.value.isEmpty())
        assertTrue(MusicPins.items.value.isEmpty())
        assertTrue(MusicSearchHistory.items.value.isEmpty())
        assertNull(MusicQueueStore.restore(context, "second"))
        assertNull(MusicFeedCache.load(context, "second"))
        MusicListeningStore.record(song("two"))
        MusicLibrary.recordPlayed(song("two"))
        MusicLibrary.toggleLike(song("two"))

        switchTo("")
        assertEquals(listOf("one"), MusicLibrary.liked.value.map { it.videoId })
        assertEquals(listOf("one"), MusicLibrary.recents.value.map { it.videoId })
        assertEquals(listOf(mine.id), MusicLibrary.playlists.value.map { it.id })
        assertEquals(listOf("one"), MusicListeningStore.allTracks().map { it.videoId })
        assertEquals(listOf("one"), MusicListeningStore.listenEvents().map { it.videoId })
        assertEquals(1, MusicTasteSignals.dontRecommendSongs().size)
        assertTrue(MusicSettings.isDisliked("bad"))
        assertEquals(1, MusicSaved.albums.value.size)
        assertEquals(1, MusicPins.items.value.size)
        assertEquals(listOf("query"), MusicSearchHistory.items.value)
        assertEquals("one", MusicQueueStore.restore(context, "")?.songs?.single()?.videoId)
        assertNotNull(MusicFeedCache.load(context, ""))

        switchTo("second")
        assertEquals(listOf("two"), MusicListeningStore.allTracks().map { it.videoId })
        assertEquals(listOf("two"), MusicLibrary.liked.value.map { it.videoId })
    }

    @Test
    fun `an import that outlives its account is stopped`() {
        val slot = MusicLibrary.currentSlot()
        switchTo("second")
        try {
            MusicLibrary.inSlot(slot) { MusicLibrary.createPlaylist("Late") }
            fail("the import went on")
        } catch (_: java.io.IOException) {
        }
        assertTrue(MusicLibrary.playlists.value.isEmpty())
    }
}
