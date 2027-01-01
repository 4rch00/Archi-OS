package com.nuvio.app.features.settings

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CatalogBlocksTest {
    private val owner = { key: String -> key.substringBefore('.', "").ifEmpty { null } }
    private val keys = listOf("pin", "a.1", "a.2", "x", "b.1", "b.2", "b.3")

    @Test
    fun whatStandsTogetherIsOneBlock() =
        assertEquals(listOf(listOf("pin"), listOf("a.1", "a.2"), listOf("x"), listOf("b.1", "b.2", "b.3")), CatalogBlocks.of(keys, owner).map { it.keys })

    @Test
    fun anAddonMovesAsAWhole() {
        assertEquals(listOf("pin", "a.1", "a.2", "b.1", "b.2", "b.3", "x"), CatalogBlocks.moveBlock(keys, "b.2", -1, 1, owner))
        assertEquals(listOf("pin", "x", "a.1", "a.2", "b.1", "b.2", "b.3"), CatalogBlocks.moveBlock(keys, "a.1", 1, 1, owner))
        assertNull(CatalogBlocks.moveBlock(keys, "a.1", -1, 1, owner), "pinned rows stay on top")
    }

    @Test
    fun oneCatalogMovesInsideAndThenPastTheWholeNextOne() {
        val inside = CatalogBlocks.moveOne(keys, "b.3", -1, 1, owner)!!
        assertEquals(listOf("pin", "a.1", "a.2", "x", "b.1", "b.3", "b.2"), inside)
        val out = CatalogBlocks.moveOne(keys, "b.1", -1, 1, owner)!!
        assertEquals(listOf("pin", "a.1", "a.2", "b.1", "x", "b.2", "b.3"), out)
        assertEquals(listOf("pin", "b.1", "a.1", "a.2", "x", "b.2", "b.3"), CatalogBlocks.moveOne(out, "b.1", -1, 1, owner))
        assertEquals(listOf("pin", "a.1", "x", "a.2", "b.1", "b.2", "b.3"), CatalogBlocks.moveOne(keys, "a.2", 1, 1, owner))
        assertNull(CatalogBlocks.moveOne(keys, "b.3", 1, 1, owner))
    }

    @Test
    fun nothingEverGetsLost() {
        var list = keys
        val random = kotlin.random.Random(4)
        repeat(3_000) {
            val key = list.drop(1).random(random)
            val by = if (random.nextBoolean()) 1 else -1
            list = (if (random.nextBoolean()) CatalogBlocks.moveOne(list, key, by, 1, owner) else CatalogBlocks.moveBlock(list, key, by, 1, owner)) ?: list
            assertEquals(keys.toSet(), list.toSet())
            assertEquals(keys.size, list.size)
            assertEquals("pin", list.first())
        }
    }
}
