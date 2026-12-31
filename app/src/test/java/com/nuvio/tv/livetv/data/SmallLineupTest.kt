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
}
