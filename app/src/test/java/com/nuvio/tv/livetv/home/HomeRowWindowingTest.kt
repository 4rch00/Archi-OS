package com.nuvio.tv.livetv.home

import com.nuvio.tv.livetv.model.LiveChannel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeRowWindowingTest {
    private fun channel(key: String) =
        LiveChannel(key, "p", "Playlist", key, null, null, null, "g", "Group", 1, "https://example.test/$key")

    @Test fun `oversized rows are requested round-robin within the shared bounded budget`() {
        // Two unlimited rows over a synthetic 197k channel list. Only the visible window and
        // lookahead are requested, shared fairly across both rows, never the whole group.
        val total = 197_281
        val keys = List(total) { "ch-$it" }
        val channels = keys.map { channel(it) }
        val rows = listOf(
            HomeLiveRow("one", HomeLiveRow.KIND_CHANNELS, "g"),
            HomeLiveRow("two", HomeLiveRow.KIND_CHANNELS, "g")
        )
        val demand = homeRowDemandKeys(
            rows,
            mapOf("one" to channels, "two" to channels),
            mapOf("one" to (0 to 5), "two" to (0 to 5))
        )
        assertTrue(demand.isNotEmpty())
        assertTrue("repository-level demand budget", demand.size <= HOME_ROW_REQUEST_BUDGET)
        assertTrue("visible window plus lookahead per row", demand.size <= 2 * (6 + HOME_ROW_LOOKAHEAD + 2))
        assertTrue("no key outside the visible window/lookahead", demand.all { key ->
            val i = key.removePrefix("ch-").toInt()
            i in 0..(5 + HOME_ROW_LOOKAHEAD)
        })
        // Both rows have the same keys here, so the union deduplicates them; distinct rows
        // below prove alternating fairness.
        val left = List(100) { channel("left-$it") }
        val right = List(100) { channel("right-$it") }
        val distinct = homeRowDemandKeys(
            rows,
            mapOf("one" to left, "two" to right),
            mapOf("one" to (0 to 47), "two" to (0 to 47))
        )
        assertTrue(distinct.size <= HOME_ROW_REQUEST_BUDGET)
        val leftCount = distinct.count { it.startsWith("left-") }
        val rightCount = distinct.count { it.startsWith("right-") }
        assertEquals("budget shared fairly", leftCount, rightCount)
        // Demand is returned in displayed/priority order: the first visible card comes first.
        assertEquals("left-0", distinct.first())
    }

    @Test fun `jumping far into an unlimited row requests only the page near the scroll position`() {
        val total = 197_281
        val channels = List(total) { channel("c$it") }
        val rows = listOf(HomeLiveRow("row", HomeLiveRow.KIND_CHANNELS, "g"))
        val demand = homeRowDemandKeys(
            rows,
            mapOf("row" to channels),
            mapOf("row" to (120_000 to 120_007))
        )
        assertTrue(demand.isNotEmpty())
        assertTrue(demand.size <= HOME_ROW_REQUEST_BUDGET)
        val indices = demand.map { it.removePrefix("c").toInt() }
        assertTrue(indices.minOrNull()!! >= 119_998)
        assertTrue(indices.maxOrNull()!! <= 120_007 + HOME_ROW_LOOKAHEAD)
    }

    @Test fun `no channel rows or empty members produce no demand`() {
        assertTrue(homeRowDemandKeys(emptyList(), emptyMap(), emptyMap()).isEmpty())
        val sports = listOf(HomeLiveRow("s", HomeLiveRow.KIND_SPORTS, ""))
        assertTrue(homeRowDemandKeys(sports, mapOf("s" to listOf(channel("a"))), emptyMap()).isEmpty())
        val row = listOf(HomeLiveRow("r", HomeLiveRow.KIND_CHANNELS, "g"))
        assertTrue(homeRowDemandKeys(row, mapOf("r" to emptyList()), emptyMap()).isEmpty())
    }

    @Test fun `unknown listings stay in the row while loaded placeholders and confirmed empties hide`() {
        val now = 1_000_000_000L
        val current = com.nuvio.tv.livetv.model.EpgProgram(now - 1_000L, now + 1_000L, "Real Show")
        val placeholder = com.nuvio.tv.livetv.model.EpgProgram(now - 1_000L, now + 1_000L, "No information")
        val members = listOf(channel("unknown"), channel("mappedUnloaded"), channel("empty"), channel("placeholder"), channel("real"))
        val row = HomeLiveRow("r", HomeLiveRow.KIND_CHANNELS, "g", hidePlaceholders = true)
        val programs = mapOf(
            "empty" to emptyList(),
            "placeholder" to listOf(placeholder),
            "real" to listOf(current)
        )
        val window = buildHomeRowWindow(
            row, members, members.size, programs,
            confirmedEmptyKeys = setOf("empty"),
            nowMs = now, offsetMinutes = 0, sequentialSetting = false
        )
        assertEquals(listOf("unknown", "mappedUnloaded", "real"), window.entries.map { it.channel.key })
        assertEquals(5, window.totalChannels)
        assertTrue(!window.hasMore)
        // Favorites keep viewer picks even when the listing is missing or placeholder.
        val favoriteRow = row.copy(source = com.nuvio.tv.livetv.model.ChannelGroup.FAVORITES)
        val favoriteWindow = buildHomeRowWindow(
            favoriteRow, members, members.size, programs,
            confirmedEmptyKeys = setOf("empty"), nowMs = now, offsetMinutes = 0, sequentialSetting = true
        )
        assertEquals(members.map { it.key }, favoriteWindow.entries.map { it.channel.key })
        assertEquals((1..members.size).toList(), favoriteWindow.entries.map { it.channel.number })
    }

    @Test fun deepScrollReadsOnlyRequestedCards() {
        var reads = 0
        val channels = object : AbstractList<LiveChannel>() {
            override val size = 197_281
            override fun get(index: Int): LiveChannel {
                reads++
                return channel("key-$index")
            }
        }
        val row = HomeLiveRow("test", HomeLiveRow.KIND_CHANNELS, "g")
        val cards = buildHomeRowWindow(row, channels, channels.size, emptyMap(), emptySet(), 100, 0, false).entries
        assertEquals(197_281, cards.size)
        assertEquals("key-175000", cards[175000].channel.key)
        assertEquals("key-0", cards.first().channel.key)
        assertEquals(2, reads)
    }

    @Test fun filteredFirstPageDoesNotConsumeLimit() {
        val list = List(50) { channel("c$it") }
        val row = HomeLiveRow("test", HomeLiveRow.KIND_CHANNELS, "g",
            sort = "ending", limit = 3, hidePlaceholders = true)
        val guide = mapOf("c49" to listOf(com.nuvio.tv.livetv.model.EpgProgram(1L, 500L, "News")))
        val cards = buildHomeRowWindow(row, list, list.size, guide,
            (0..30).mapTo(HashSet()) { "c$it" }, 100, 0, false).entries
        assertEquals(listOf("c49", "c31", "c32"), cards.map { it.channel.key })
    }

    @Test fun `more than 1024 missing listings filter before limit and refresh with changing guide data`() {
        val total = 2_500
        val list = List(total) { channel("c$it") }
        val now = 1_000_000L
        val row = HomeLiveRow("r", HomeLiveRow.KIND_CHANNELS, "g",
            sort = "ending", limit = 4, hidePlaceholders = true)
        val empty = (0 until 1_500).mapTo(HashSet()) { "c$it" }
        fun show(start: Long, stop: Long, title: String) =
            com.nuvio.tv.livetv.model.EpgProgram(start, stop, title)
        val firstGuide = mapOf(
            "c2000" to listOf(show(now - 1_000, now + 5_000, "Mid")),
            "c1800" to listOf(show(now - 1_000, now + 2_000, "Early")),
            "c1500" to listOf(show(now - 1_000, now + 9_000, "Late"))
        )
        val first = buildHomeRowWindow(row, list, list.size, firstGuide, empty, now, 0, false)
        // Ending sort uses earliest stop first, filtering runs over all 1,500 missing keys, and
        // only the requested limit is exposed; the remainder is still in source order.
        assertEquals(listOf("c1800", "c2000", "c1500", "c1501"), first.entries.map { it.channel.key })
        assertEquals(4, first.entries.size)
        assertEquals(total, first.totalChannels)

        // Guide data changes: one listing disappears, another becomes empty, and a new earliest
        // listing appears later in the source order. The rebuilt window reflects the new snapshot.
        val emptyNext = HashSet(empty).apply { add("c1501") }
        val secondGuide = mapOf(
            "c1600" to listOf(show(now - 1_000, now + 500, "Soon")),
            "c1800" to listOf(show(now - 1_000, now + 7_000, "Later"))
        )
        val second = buildHomeRowWindow(row, list, list.size, secondGuide, emptyNext, now, 0, false)
        assertEquals(listOf("c1600", "c1800", "c1500", "c1502"), second.entries.map { it.channel.key })
        // Old snapshot stays immutable and is not silently rewritten by the new guide data.
        assertEquals(listOf("c1800", "c2000", "c1500", "c1501"), first.entries.map { it.channel.key })
    }
}
