package com.nuvio.tv.music

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue

/** Two devices' music comes together the same way whichever one combines it, and nothing counts twice. */
class MusicSyncDocTest {
    private fun data(vararg ids: String): Map<String, JsonElement> = ids.associateWith { JsonPrimitive("song $it") }
    private fun doc(section: SyncSection, key: String = "me") = MusicSyncDoc(mapOf(key to section)).normalized()
    private fun liked(items: Map<String, SyncItem>) = SyncSection().with(MusicSyncDoc.LIKED, items)
    private fun MusicSyncDoc.likes(key: String = "me") = sections.getValue(key).live(MusicSyncDoc.LIKED).map { it.key }.sorted()
    private fun play(at: Long, id: String, heard: Long = 100) = MusicListenEvent(at, id, "Artist", "Title $id", heard)
    private val now = 1_800_000_000_000L

    @Test
    fun combiningIsTheSameInEitherOrderAndTwice() {
        val a = doc(liked(MusicSyncDoc.capture(emptyMap(), data("one", "two"), now, joined = true)).copy(plays = listOf(play(1, "one", 5), play(2, "two"))))
        val b = doc(liked(MusicSyncDoc.capture(emptyMap(), data("two", "three"), now + 50, joined = true)).copy(plays = listOf(play(1, "one", 9), play(3, "one"))))
        val ab = a.merge(b)
        assertEquals(ab, b.merge(a))
        assertEquals(ab, ab.merge(a).merge(b))
        assertEquals(listOf("one", "three", "two"), ab.likes())
        assertEquals(listOf(9L, 100L, 100L), ab.sections.getValue("me").plays.map { it.heardMs })
        assertEquals(ab, MusicSyncDoc.decode(ab.encode()))
        assertEquals(ab.toJson().toString(), b.merge(a).toJson().toString())
    }

    @Test
    fun aRemovalCarriesOverAndALaterLikeBringsItBack() {
        val start = MusicSyncDoc.capture(emptyMap(), data("one", "two"), now, joined = false)
        val removed = MusicSyncDoc.capture(start, data("two"), now + 1000, joined = true)
        val merged = doc(liked(start)).merge(doc(liked(removed)))
        assertEquals(listOf("two"), merged.likes())
        val again = MusicSyncDoc.capture(removed, data("one", "two"), now + 2000, joined = true)
        assertEquals(listOf("one", "two"), merged.merge(doc(liked(again))).likes())
    }

    @Test
    fun aDeviceThatJoinsLaterNeitherRemovesNorBringsBack() {
        val shared = MusicSyncDoc.capture(MusicSyncDoc.capture(emptyMap(), data("gone", "kept"), now, true), data("kept"), now + 5, true)
        val joining = MusicSyncDoc.capture(shared, data("gone", "mine"), now + 10, joined = false)
        assertEquals(listOf("kept", "mine"), doc(liked(joining)).likes())
    }

    @Test
    fun aListLostAsAWholeIsNotRemovedEverywhere() {
        val many = data(*(1..30).map { "s$it" }.toTypedArray())
        val known = MusicSyncDoc.capture(emptyMap(), many, now, joined = true)
        assertEquals(30, MusicSyncDoc.capture(known, emptyMap(), now + 1, joined = true).count { it.value.live })
        assertEquals(29, MusicSyncDoc.capture(known, many - "s1", now + 1, joined = true).count { it.value.live })
    }

    @Test
    fun newSongsGoInFrontAndWhatWasAddedMeanwhileStays() {
        val items = MusicSyncDoc.capture(emptyMap(), data("b", "a"), now, joined = true)
        assertEquals(listOf("b", "a", "just now"), MusicSyncDoc.apply(items, listOf("a", "just now"), { it }, { id, _ -> id }))
        assertEquals(listOf("b", "a"), MusicSyncDoc.apply(items, emptyList<String>(), { it }, { id, _ -> id }))
    }

    @Test
    fun aPlaylistKeepsItsOrder() {
        val songs = MusicSyncDoc.songsOf("p")
        var s = SyncSection().with(MusicSyncDoc.PLAYLISTS, MusicSyncDoc.capture(emptyMap(), data("p"), now, true))
            .with(songs, MusicSyncDoc.capture(emptyMap(), data("a", "b", "c"), now, true, newestFirst = false))
        assertEquals(listOf("a", "b", "c"), MusicSyncDoc.songOrder(s, "p"))
        assertTrue(s === MusicSyncDoc.captureOrder(s, "p", listOf("a", "b", "c"), now))
        s = MusicSyncDoc.captureOrder(s, "p", listOf("c", "a", "b"), now + 1)
        val other = s.with(songs, MusicSyncDoc.capture(s.list(songs), data("a", "b", "c", "d"), now + 9, true, newestFirst = false))
        assertEquals(listOf("c", "a", "b", "d"), MusicSyncDoc.songOrder(doc(s).merge(doc(other)).sections.getValue("me"), "p"))
        val deleted = doc(other.with(MusicSyncDoc.PLAYLISTS, MusicSyncDoc.capture(other.list(MusicSyncDoc.PLAYLISTS), emptyMap(), now + 20, true)))
        assertTrue(deleted.sections.getValue("me").list(songs).isEmpty())
    }

    @Test
    fun accountsStayApartUnlessOneIsTheOtherByName() {
        val byName = doc(liked(MusicSyncDoc.capture(emptyMap(), data("one"), now, true)).copy(weak = true), "name")
        val byMail = doc(liked(MusicSyncDoc.capture(emptyMap(), data("two"), now, true)).copy(alt = setOf("name")), "mail")
        val other = doc(liked(MusicSyncDoc.capture(emptyMap(), data("three"), now, true)), MusicSyncDoc.SIGNED_OUT)
        val all = byName.merge(other).merge(byMail)
        assertEquals(setOf("mail", MusicSyncDoc.SIGNED_OUT), all.sections.keys)
        assertEquals(listOf("one", "two"), all.likes("mail"))
        assertEquals(listOf("three"), all.likes(MusicSyncDoc.SIGNED_OUT))
        assertEquals("mail", all.resolve("name"))
        assertEquals(all, byMail.merge(byName).merge(other))
    }

    @Test
    fun daysOfEachDeviceAreKeptApart() {
        val a = doc(SyncSection(days = mapOf("phone" to mapOf(10L to listOf(3L, 300L, 200L)))))
        val b = doc(SyncSection(days = mapOf("tv" to mapOf(10L to listOf(1L, 100L, 0L)), "phone" to mapOf(10L to listOf(2L, 200L, 200L)))))
        val days = a.merge(b).sections.getValue("me").days
        assertEquals(listOf(3L, 300L, 200L), days.getValue("phone").getValue(10L))
        assertEquals(listOf(1L, 100L, 0L), days.getValue("tv").getValue(10L))
    }

    @Test
    fun aDamagedCopyIsNoCopy() {
        assertNull(MusicSyncDoc.decode("gz1:nonsense"))
        assertNull(MusicSyncDoc.decode(""))
        assertFalse(MusicSyncDoc().hasMusic)
    }

    @Test
    fun aSongInTwoPlacesIsWrittenOnce() {
        val song = kotlinx.serialization.json.JsonObject(mapOf("t" to kotlinx.serialization.json.JsonPrimitive("A long enough title")))
        val other = kotlinx.serialization.json.JsonObject(mapOf("t" to kotlinx.serialization.json.JsonPrimitive("Another")))
        val doc = MusicSyncDoc(
            mapOf(
                "me" to SyncSection(lists = mapOf("liked" to mapOf("a" to SyncItem(5, song), "b" to SyncItem(6, other), "c" to SyncItem(7, null)))),
                "none" to SyncSection(lists = mapOf("liked" to mapOf("a" to SyncItem(9, song))))
            )
        )
        assertEquals(1, Regex("A long enough title").findAll(doc.toJson().toString()).count())
        assertEquals(doc, MusicSyncDoc.decode(doc.encode()))
        // the form from before, with each song in full
        val before = """{"version":1,"sections":{"me":{"lists":{"liked":{"a":{"t":5,"d":{"t":"A long enough title"}},"c":{"t":7}}}}}}"""
        assertEquals(
            MusicSyncDoc(mapOf("me" to SyncSection(lists = mapOf("liked" to mapOf("a" to SyncItem(5, song), "c" to SyncItem(7, null)))))),
            MusicSyncDoc.decode(before)
        )
    }
}
