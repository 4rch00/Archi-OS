package com.nuvio.app.core.sync

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

class SetupLeaderTest {
    private fun entry(v: String) = JsonObject(mapOf("t" to JsonPrimitive("str"), "v" to JsonPrimitive(v)))
    private fun setup(vararg values: Pair<String, String>) = JsonObject(values.associate { it.first to entry(it.second) })
    private fun settled(here: JsonObject, there: JsonObject, known: Boolean = true): Map<String, JsonElement> =
        LinkedHashMap<String, JsonElement>(there + here).also { SetupLeader.settle(it, here, there, known, own = "phone") }

    @Test
    fun theOtherDeviceDecides() {
        val here = setup("playlists" to "mine", "favorites" to "my stars", "group_order_p2" to "mine")
        val there = setup("playlists" to "theirs", "favorites" to "their stars", "group_order_p2" to "theirs", "archi_leader" to "pc|PC|desktop|5")
        val out = settled(here, there)
        assertEquals(entry("theirs"), out["playlists"])
        assertEquals(entry("theirs"), out["group_order_p2"])
        assertEquals(entry("my stars"), out["favorites"])
    }

    @Test
    fun theNewestWordCounts() {
        val here = setup("playlists" to "mine", "archi_leader" to "phone|Phone|mobile|9")
        val there = setup("playlists" to "theirs", "archi_leader" to "pc|PC|desktop|5")
        assertEquals(entry("mine"), settled(here, there)["playlists"])
        // Fresh after an installation there is nothing yet to decide with.
        assertEquals(entry("phone|Phone|mobile|9"), settled(here, there, known = false)["archi_leader"])
        val off = setup("playlists" to "mine", "archi_leader" to "|||12")
        assertEquals(entry("|||12"), settled(off, there)["archi_leader"])
    }

    @Test
    fun whoeverWatchesKeepsHisOwn() {
        assertFalse(SetupLeader.isSetup("favorites_p3"))
        assertFalse(SetupLeader.isSetup("recent"))
        assertTrue(SetupLeader.isSetup("playlists"))
        assertEquals("PC", SetupLeader.read("pc|PC|desktop|5")?.name)
        assertEquals(null, SetupLeader.read("|||5"))
        assertEquals(null, SetupLeader.read("nonsense"))
    }
}
