package com.nuvio.app.features.streams

import kotlin.test.Test
import kotlin.test.assertEquals

class SourceNamesTest {
    private val one = addressSign("https://a.example/one/manifest.json")
    private val two = addressSign("https://a.example/two")

    @Test
    fun aCollectionIsFoundByItsAddressWhateverItIsCalled() {
        assertEquals(one, addressSign("HTTPS://a.example/one/"))
        val shared = SourceChoice(listOf("* Films", "Films", "Add-on"), mapOf("* Films" to "V1", "Films" to "V2"), setOf("* Films"), mapOf("* Films" to one, "Films" to two))
        // This device read the first collection when it had no star yet.
        val here = shared.onThisDevice(mapOf(one to "Films", two to "Films 2")) { it }
        assertEquals(listOf("Films", "Films 2", "Add-on"), here.order)
        assertEquals("V1", here.names["Films"])
        assertEquals("V2", here.names["Films 2"])
        val back = here.copy(names = here.names + ("Films 2" to "New")).forAllDevices(shared, mapOf("Films" to one, "Films 2" to two)::get) { it }
        assertEquals(shared.order, back.order)
        assertEquals(mapOf("* Films" to "V1", "Films" to "New"), back.names)
        assertEquals(shared.addresses, back.addresses)
    }

    @Test
    fun anOldChoiceWithoutAddressesIsStillReadByName() {
        val old = SourceChoice(listOf("B", "A"), mapOf("B" to "Mine"))
        val here = old.onThisDevice(mapOf(one to "A", two to "B")) { it }
        assertEquals(listOf("B", "A"), here.order)
        assertEquals(mapOf("B" to two, "A" to one), here.forAllDevices(old, mapOf("A" to one, "B" to two)::get) { it }.addresses)
    }
}
