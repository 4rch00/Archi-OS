package com.nuvio.app.features.iptv.sync

import com.nuvio.app.core.sync.SharedSources
import com.nuvio.app.features.iptv.IptvTvFavorites
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SharedSetupTest {
    private fun entry(v: String) = JsonObject(mapOf("t" to JsonPrimitive("str"), "v" to JsonPrimitive(v)))
    private fun setup(vararg parts: Pair<String, String>) = JsonObject(parts.associate { it.first to entry(it.second) })
    private fun JsonObject.value(key: String) = getValue(key).jsonObject.getValue("v").jsonPrimitive.content
    private fun JsonObject.ids() = Json.parseToJsonElement(value("playlists")).jsonArray.map { it.jsonObject.getValue("id").jsonPrimitive.content }
    private fun JsonObject.list(key: String) = Json.parseToJsonElement(value(key)).jsonArray.map { it.jsonPrimitive.content }

    private val one = """{"id":"a","name":"A","url":"http://a"}"""
    private val two = """{"id":"b","name":"B","url":"http://b"}"""

    @Test
    fun whatOnlyOneProfileHadIsThereForAll() {
        val shared = SharedSources.of(setup("playlists" to "[$one]", "playlists_p2" to "[$one,$two]"))
        assertEquals(listOf("a", "b"), shared.ids())
        assertFalse("playlists_p2" in shared)
    }

    @Test
    fun theSameSourceUnderAnotherIdKeepsItsFavourites() {
        val twin = """{"id":"x","name":"A","url":"http://a/"}"""
        val shared = SharedSources.of(setup("playlists" to "[$one]", "playlists_p2" to "[$twin]", "favorites_p2" to """["x|1|Eins"]"""))
        assertEquals(listOf("a"), shared.ids())
        assertEquals(listOf("a|1|Eins"), shared.list("favorites_p2"))
    }

    @Test
    fun addonFavouritesGetTheNameTheTvKnows() {
        val shared = SharedSources.of(setup("favorites" to """["addon_0af1|item7|ORF 1","addon_0af1||ORF 2","b|t|C"]"""))
        assertEquals(listOf("addon_0af1||ORF 1", "addon_0af1||ORF 2", "b|t|C"), shared.list("favorites"))
    }

    @Test
    fun aRemovedSourceDoesNotComeBackFromAnOldProfileList() {
        val before = setup("playlists" to "[$one,$two]", "playlists_p2" to "[$one,$two]")
        val merged = LiveTvMerge.merge(before, setup("playlists" to "[$one]"), before, true, setOf("b"))
        assertEquals(listOf("a"), merged.ids())
    }

    @Test
    fun favouritesFromTwoDevicesBothStay() {
        val merged = LiveTvMerge.merge(
            setup("playlists" to "[$one]", "favorites" to """["1","2","3"]"""),
            setup("playlists" to "[$one]", "favorites" to """["1","3","4"]"""),
            setup("playlists" to "[$one]", "favorites" to """["1","2","3","5"]"""), true, emptySet(),
        )
        assertEquals(setOf("1", "3", "4", "5"), merged.list("favorites").toSet())
    }

    @Test
    fun aMissingListOrSignInTakesNothingAway() {
        val full = setup("playlists" to "[$one]", "favorites" to """["1"]""", "favorites_p2" to """["2"]""", "archi_seerr" to "s")
        val poor = setup("playlists" to "[$one]")
        for (merged in listOf(LiveTvMerge.merge(full, poor, full, true, emptySet()), LiveTvMerge.merge(full, full, poor, true, emptySet()))) {
            assertEquals(listOf("1"), merged.list("favorites"))
            assertEquals(listOf("2"), merged.list("favorites_p2"))
            assertEquals("s", merged.value("archi_seerr"))
        }
        val out = LiveTvMerge.merge(full, setup("playlists" to "[$one]", "archi_seerr" to ""), full, true, emptySet())
        assertTrue(out.value("archi_seerr").isEmpty())
    }
}
