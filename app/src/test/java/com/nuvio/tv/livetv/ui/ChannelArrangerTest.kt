package com.nuvio.tv.livetv.ui

import com.nuvio.tv.livetv.model.LiveChannel
import org.junit.Assert.assertEquals
import org.junit.Test

class ChannelArrangerTest {
    private val list = "abcdef".map { c ->
        LiveChannel("$c", "p", "P", "$c", null, null, null, "g", "g", 1, "https://example.test/$c")
    }

    private fun moved(keys: String, delta: Int) =
        ChannelArranger.moveTogether(list, keys.map { it.toString() }.toSet(), delta).joinToString("") { it.key }

    @Test
    fun `one channel moves up and down and stops at the ends`() {
        assertEquals("acbdef", moved("b", 1))
        assertEquals("bacdef", moved("b", -1))
        assertEquals("acdefb", moved("b", 99))
        assertEquals("bacdef", moved("b", -99))
    }

    @Test
    fun `several channels come together and move as one`() {
        assertEquals("abdcef", moved("bd", 0))
        assertEquals("acbdef", moved("bd", 1))
        assertEquals("bdacef", moved("bd", -5))
        assertEquals("acefbd", moved("bd", 50))
        assertEquals("abcdef", moved("", 3))
    }

    @Test
    fun `favorites without a channel right now keep their place behind their neighbor`() {
        val saved = listOf("gone0", "a", "gone1", "gone2", "b", "c")
        assertEquals(listOf("gone0", "c", "a", "gone1", "gone2", "b"), com.nuvio.tv.livetv.data.reorderedKeys(saved, listOf("c", "a", "b", "other")))
    }
}
