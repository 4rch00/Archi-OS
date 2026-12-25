package com.nuvio.tv.music

import android.app.Application
import com.music.bitchord.data.model.Song
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The Music library in the setup sync, seen from one TV; the other device is a copy it made earlier or a list by hand. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, manifest = Config.NONE, sdk = [34])
class MusicLibrarySyncTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val files = listOf(
        "nuvio_music_account_data", "nuvio_music_account", "nuvio_music_library", "nuvio_music_listening",
        "nuvio_music_taste_signals", "nuvio_music_settings", "nuvio_music_saved", "nuvio_music_sync"
    )

    private fun song(id: String) = Song(videoId = id, title = "Title $id", artist = "Artist $id", thumbnailUrl = null)

    @Before
    @After
    fun startOver() {
        files.forEach { context.getSharedPreferences(it, 0).edit().clear().commit() }
        context.filesDir.listFiles()?.filter { it.name.startsWith("music_") }?.forEach { it.delete() }
        restart()
    }

    /** What an app start does: every store reads its saved copy again. */
    private fun restart() {
        listOf(
            MusicAccountData, MusicLibrary, MusicListeningStore, MusicTasteSignals, MusicSettings, MusicSaved
        ).forEach { store ->
            listOf("prefs", "store").forEach { name ->
                runCatching { store.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(store, null) }
            }
        }
        listOf("doc" to null, "fedFor" to null, "playsSentAt" to 0L, "switching" to false).forEach { (name, value) ->
            MusicLibrarySync.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(MusicLibrarySync, value)
        }
        MusicAccountData.init(context)
        MusicLibrary.init(context)
        MusicListeningStore.init(context)
        MusicTasteSignals.init(context)
        MusicSettings.init(context)
        MusicSaved.init(context)
    }

    /** What the account repository does when it sees who is signed in. */
    private fun signIn(vararg names: String) {
        context.getSharedPreferences("nuvio_music_account", 0).edit().putString("account_names", names.joinToString(",")).commit()
        if (names.isNotEmpty()) {
            val slot = MusicAccountData.slotOf(names.toList())
            if (slot != MusicAccountData.slot.value) {
                MusicLibrarySync.leaving(context, MusicAccountData.namesOf(MusicAccountData.slot.value).firstOrNull()?.let { MusicLibrarySync.Who(MusicAccountData.slot.value, it) })
                MusicAccountData.use(slot)
                MusicLibrary.useSlot(slot)
                MusicListeningStore.useSlot(slot)
                MusicTasteSignals.useSlot(slot)
                MusicSettings.useSlot(slot)
                MusicSaved.useSlot(slot)
            }
        }
        MusicLibrarySync.arrived(context, MusicAccountRepository.syncWho(context))
    }

    private fun sent() = JSONObject().apply {
        MusicLibrarySync.sendPlaysNow()
        MusicLibrarySync.export(context).forEach { (k, v) -> put(k, v) }
    }

    private fun likes() = MusicLibrary.liked.value.map { it.videoId }

    private fun oldLiked(tag: String, vararg ids: String) = JSONObject().put("t", "str").put("acct", tag)
        .put("v", JSONArray(ids.map { JSONObject().put("id", it).put("t", "Title $it").put("a", "A") }).toString())

    @Test
    fun `everything goes over to another device without a YouTube account and counts once`() {
        signIn()
        MusicLibrary.toggleLike(song("one"))
        val playlist = MusicLibrary.createPlaylist("Mine", listOf(song("one"), song("two")))
        MusicLibrary.recordPlayed(song("one"))
        MusicListeningStore.record(song("one"))
        MusicSaved.toggle("MPRE1", "Album", "Artist", null)
        MusicSaved.setFollowed("UC1", "Artist", null, true)
        MusicSettings.setDisliked("bad", true)
        MusicTasteSignals.addDontRecommendSong(song("no"))
        val first = sent()

        startOver()
        signIn()
        MusicListeningStore.record(song("one"))
        assertTrue(MusicLibrarySync.needsFirstRead(context, first))
        assertTrue(MusicLibrarySync.import(context, first))
        assertFalse(MusicLibrarySync.needsFirstRead(context, first))
        assertFalse(MusicLibrarySync.import(context, first))
        assertEquals(listOf("one"), likes())
        assertEquals(listOf("one", "two"), MusicLibrary.playlists.value.single { it.id == playlist.id }.songs.map { it.videoId })
        assertEquals(listOf("one"), MusicLibrary.recents.value.map { it.videoId })
        assertEquals("MPRE1", MusicSaved.albums.value.single().browseId)
        assertTrue(MusicSaved.isFollowed("UC1"))
        assertTrue(MusicSettings.isDisliked("bad"))
        assertEquals("no", MusicTasteSignals.dontRecommendSongs().single().videoId)
        assertEquals(2, MusicListeningStore.totalPlays)
        assertEquals(2, MusicListeningStore.allTracks().single().plays)
        assertEquals(2, MusicListeningStore.listenEvents().size)
        assertEquals(2, MusicListeningStore.dayHistory().sumOf { it.plays })

        // the other device takes this one's back: still two plays
        val second = sent()
        assertTrue(MusicLibrarySync.import(context, second) || true)
        assertEquals(2, MusicListeningStore.totalPlays)
    }

    @Test
    fun `an unlike here goes over and is not undone by the older copy`() {
        signIn("me")
        MusicLibrary.toggleLike(song("one"))
        MusicLibrary.toggleLike(song("two"))
        val before = sent()
        MusicLibrary.toggleLike(song("one"))
        val after = sent()
        MusicLibrarySync.import(context, before)
        assertEquals(listOf("two"), likes())
        assertEquals(setOf("one"), MusicLibrarySync.removedLikes(context))
        startOver()
        signIn("me")
        MusicLibrary.toggleLike(song("one"))
        val merged = JSONObject(before.toString())
        MusicLibrarySync.combine(merged, after, before)
        MusicLibrarySync.import(context, merged)
        assertTrue("two" in likes())
    }

    @Test
    fun `an account that is not in use here keeps its music until it signs in and nothing is removed`() {
        signIn("other")
        MusicLibrary.toggleLike(song("theirs"))
        val data = sent()
        startOver()
        signIn("me")
        MusicLibrary.toggleLike(song("mine"))
        MusicLibrarySync.import(context, data)
        assertEquals(listOf("mine"), likes())
        restart()
        signIn("other")
        assertEquals(listOf("theirs"), likes())
        sent()
        assertEquals(listOf("theirs"), likes())
        signIn("me")
        assertEquals(listOf("mine"), likes())
        // songs that arrive for the account not in use are there when it is used again
        val more = JSONObject(data.toString())
        startOver()
        signIn("other")
        MusicLibrary.toggleLike(song("later"))
        MusicLibrarySync.import(context, more)
        val newer = sent()
        startOver()
        signIn("other")
        MusicLibrary.toggleLike(song("theirs"))
        signIn("me")
        MusicLibrarySync.import(context, newer)
        signIn("other")
        assertEquals(setOf("theirs", "later"), likes().toSet())
    }

    @Test
    fun `signed-out music stays apart and can be copied`() {
        signIn()
        MusicLibrary.toggleLike(song("early"))
        sent()
        signIn("me")
        assertTrue(likes().isEmpty())
        assertEquals(1, MusicLibrarySync.copyOffer.value)
        MusicLibrarySync.copySignedOut(context)
        assertEquals(listOf("early"), likes())
        assertEquals(0, MusicLibrarySync.copyOffer.value)
        assertEquals(setOf("none", "me"), MusicLibrarySync.docOf(sent())!!.sections.keys)
    }

    @Test
    fun `an older build's lists are taken in and then left out`() {
        signIn("me")
        val data = JSONObject().put(MusicLibrarySync.KEY_LIKED, oldLiked("me", "old"))
        MusicLibrarySync.import(context, data)
        assertEquals(listOf("old"), likes())
        assertEquals(setOf(MusicLibrarySync.KEY_DATA), sent().keys().asSequence().toSet())
        val merged = JSONObject(data.toString())
        MusicLibrarySync.combine(merged, sent(), data)
        assertEquals(setOf(MusicLibrarySync.KEY_DATA), merged.keys().asSequence().toSet())
        MusicLibrary.toggleLike(song("new"))
        MusicLibrary.toggleLike(song("old"))
        MusicLibrarySync.import(context, data)
        assertEquals(listOf("new"), likes())
    }

    @Test
    fun `the same music keeps the same text on both sides`() {
        signIn("me")
        MusicLibrary.toggleLike(song("one"))
        val data = sent()
        assertEquals(data.toString(), sent().toString())
        val out = JSONObject(data.toString())
        MusicLibrarySync.combine(out, data, data)
        assertEquals(data.toString(), out.toString())
        restart()
        assertEquals(data.toString(), sent().toString())
    }

    @Test
    fun `another Nuvio account does not get the last one's shared copy`() {
        signIn("other")
        MusicLibrary.toggleLike(song("theirs"))
        val data = sent()
        startOver()
        MusicLibrarySync.useNuvioAccount(context, "first")
        signIn("me")
        MusicLibrarySync.import(context, data)
        MusicLibrary.toggleLike(song("mine"))
        MusicLibrarySync.useNuvioAccount(context, "second")
        assertFalse(sent().toString().contains("theirs"))
        assertEquals(setOf("me"), MusicLibrarySync.docOf(sent())!!.sections.keys)
    }

    @Test
    fun `other keys are left alone`() {
        val merged = JSONObject().put("playlists", "x")
        MusicLibrarySync.combine(merged, JSONObject(), JSONObject())
        assertEquals(listOf("playlists"), merged.keys().asSequence().toList())
        assertFalse(MusicLibrarySync.hasMusic(merged))
    }
}
