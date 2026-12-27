package com.nuvio.app.features.streams

import kotlin.test.Test
import kotlin.test.assertEquals

class SourceChoiceTest {
    private val groups = listOf("addon:a", "addon:b", "plugin:x", "server:jelly")

    @Test
    fun withoutAChoiceNothingMoves() = assertEquals(groups, SourceChoice().sorted(groups, { it }))

    @Test
    fun allKindsStandMixedAndNewOnesComeLast() {
        val choice = SourceChoice(order = listOf("server:jelly", "plugin:x", "addon:a"))
        assertEquals(listOf("server:jelly", "plugin:x", "addon:a", "addon:b"), choice.sorted(groups, { it }))
        assertEquals(listOf("addon:b", "server:jelly", "plugin:x", "addon:a"), choice.sorted(groups, { it }, onTop = { it == "addon:b" }))
    }

    @Test
    fun anEmptyNameIsTheSourcesOwn() {
        assertEquals("Mine", SourceChoice(names = mapOf("a" to "Mine")).nameOf("a", "Own"))
        assertEquals("Own", SourceChoice(names = mapOf("a" to " ")).nameOf("a", "Own"))
    }
}
