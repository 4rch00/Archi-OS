package com.nuvio.app.music

import android.app.Application
import com.nuvio.app.livetv.sync.mergeLiveTvSetups
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** The music in the synced Live TV setup keeps what both devices have, through the setup's own merge. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class MusicSetupMergeTest {
    private fun text(value: String) = JsonObject(mapOf("t" to JsonPrimitive("str"), "v" to JsonPrimitive(value)))

    private fun setup(vararg liked: Pair<String, SyncItem>, old: Boolean = false): JsonObject {
        val doc = MusicSyncDoc(mapOf("me" to SyncSection(lists = mapOf(MusicSyncDoc.LIKED to mapOf(*liked)))))
        val music = mapOf(MusicLibrarySync.KEY_DATA to text(doc.encode()), "theme" to text("dark"))
        return JsonObject(if (old) music + (MusicLibrarySync.KEY_LIKED to text("[]")) else music)
    }

    private fun song(at: Long) = SyncItem(at, JsonPrimitive("song"))

    private fun likes(merged: JsonObject): Set<String> =
        MusicSyncDoc.decode(merged.getValue(MusicLibrarySync.KEY_DATA).jsonObject.getValue("v").jsonPrimitive.content)!!
            .sections.getValue("me").live(MusicSyncDoc.LIKED).map { it.key }.toSet()

    @Test
    fun bothSidesLikesAreKeptOnTheFirstSync() {
        val merged = mergeLiveTvSetups(null, setup("a" to song(5), old = true), setup("b" to song(6)), true, emptySet())
        assertEquals(setOf("a", "b"), likes(merged))
        assertFalse(MusicLibrarySync.KEY_LIKED in merged)
    }

    @Test
    fun aLikeTakenOffElsewhereStaysOff() {
        val base = setup("a" to song(5), "b" to song(6))
        val here = setup("a" to song(5), "b" to song(6), "c" to song(8))
        val there = setup("a" to SyncItem(7, null), "b" to song(6))
        val merged = mergeLiveTvSetups(base, here, there, false, emptySet())
        assertEquals(setOf("b", "c"), likes(merged))
        assertEquals(text("dark"), merged["theme"])
    }

    @Test
    fun aSetupWithoutMusicIsLeftAlone() {
        val merged = mergeLiveTvSetups(null, JsonObject(mapOf("theme" to text("dark"))), JsonObject(emptyMap()), true, emptySet())
        assertEquals(setOf("theme"), merged.keys)
    }
}
