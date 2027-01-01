package com.nuvio.tv.livetv.data

import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.livetv.model.LiveUserState
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SmallLineupTest {
    private fun channel(source: String, number: Int, group: String) = LiveChannel(
        key = "$source|$number", sourceId = source, sourceName = source, name = "Channel $number", tvgId = null, tvgName = null,
        logo = null, groupId = "$source:$group", group = group, number = number, url = "http://example.test/$number",
    )

    @Test
    fun `a giant list keeps what is used and the own language`() {
        val giant = (1..40_000).map { channel("big", it, if (it > 39_000) "DE | Sport" else "XX") }
        val small = (1..500).map { channel("small", it, "XX") }
        val cut = SmallLineup.of(giant + small, LiveUserState(favorites = listOf("big|30000")), locale = Locale.GERMANY)
        val keys = cut.mapTo(HashSet()) { it.key }
        assertTrue("big|30000" in keys)
        assertTrue((39_001..40_000).all { "big|$it" in keys })
        assertTrue(small.all { it.key in keys })
        assertEquals(500 + 1 + SmallLineup.ROOM, cut.size)
        assertEquals(cut.sortedBy { it.sourceId + it.number.toString().padStart(6, '0') }.map { it.key }, cut.map { it.key })
    }

    @Test
    fun `ordinary lists stay whole`() {
        val list = (1..5_000).map { channel("a", it, "XX") }
        assertSame(list, SmallLineup.of(list, LiveUserState(), locale = Locale.GERMANY))
    }

    @Test
    fun `many ordinary lists together do not fill a small TV`() {
        val gate = SmallLineup.Gate(LiveUserState(favorites = listOf("addon30|7")), emptySet(), Locale.GERMANY)
        var size = 0
        val kept = HashSet<String>()
        fun read(source: String, count: Int, addon: Boolean, group: String = "XX") = (1..count).forEach {
            val c = channel(source, it, group)
            if (gate.lets(c.key, c.name, c.group, c.groupId, addon, size)) { size++; kept += c.key }
        }
        (1..33).forEach { read("addon$it", 5_000, addon = true) }
        assertTrue("addon30|7" in kept)
        assertEquals(SmallLineup.ADDONS + 1, size)
        // Your own list comes after them and still has its full room.
        read("mine", 12_000, addon = false)
        assertEquals(12_000, kept.count { it.startsWith("mine|") })
        // And what speaks your language gets in where the rest has to stay out.
        read("late", 100, addon = true, group = "DE | Sport")
        assertEquals(100, kept.count { it.startsWith("late|") })
    }
}
