package com.nuvio.app.features.iptv

import kotlin.test.Test
import kotlin.test.assertEquals

class IptvTvFavoritesTest {
    private fun ch(key: String, source: String, tvg: String?, name: String) = LiveChannel(
        key = key, sourceId = source, sourceName = "TV", name = name, tvgId = tvg, tvgName = null, logo = null,
        group = "24/7", number = 1, url = "http://x/$key", headers = emptyMap(), catchup = null, drm = null,
    )

    private val channels = listOf(
        ch("pl:1", "pl", "tvg-id-channel238", "24/7: Family Matters"),
        ch("pl:2", "pl", "", "No Tvg Channel"),
        ch("pl:3", "pl", "tvg-9", "Renamed by provider"),
        ch("other:1", "other", "tvg-id-channel238", "24/7: Family Matters"),
    )

    @Test
    fun tvFavouritesFindTheSameChannelHere() {
        val tv = listOf(
            "pl|tvg-id-channel238|24/7: Family Matters",
            "pl||No Tvg Channel#2",            // the TV's second copy of a channel
            "pl|tvg-9|Old name",                 // name changed: not guessed
            "gone|tvg-1|Not in any playlist",
        )
        assertEquals(setOf("pl:1", "pl:2"), IptvTvFavorites.matching(channels, tv))
    }

    @Test
    fun favouritesFollowTheTvOrderNotTheChannelOrder() {
        // Alphabetical channel list, but the TV has Charlie, Alpha, Bravo.
        val list = listOf(
            ch("pl:a", "pl", "tvg-a", "Alpha"),
            ch("pl:b", "pl", "tvg-b", "Bravo"),
            ch("pl:c", "pl", "tvg-c", "Charlie"),
        )
        val tv = listOf("pl|tvg-c|Charlie", "pl|tvg-a|Alpha", "pl|tvg-b|Bravo")
        assertEquals(listOf("pl:c", "pl:a", "pl:b"), IptvTvFavorites.orderedMatches(list, tv))
    }

    @Test
    fun starringHereWritesTheTvForm() {
        val c = channels.first()
        assertEquals("pl|tvg-id-channel238|24/7: Family Matters", IptvTvFavorites.keyFor(c))
        assertEquals(listOf("pl||No Tvg Channel"), IptvTvFavorites.without(listOf(IptvTvFavorites.keyFor(c), "pl||No Tvg Channel"), c))
    }

    @Test
    fun editingKeepsTheChosenOrderAndFavouritesOfPlaylistsThatAreNotLoaded() {
        val tv = listOf("pl||No Tvg Channel#2", "off|tvg-1|Channel of a switched-off playlist", "pl|tvg-9|Renamed by provider")
        val chosen = listOf(channels[2], channels[0])
        assertEquals(
            listOf(
                "pl|tvg-9|Renamed by provider",
                "pl|tvg-id-channel238|24/7: Family Matters",
                "off|tvg-1|Channel of a switched-off playlist",
            ),
            IptvTvFavorites.reordered(channels, tv, chosen),
        )
    }

    @Test
    fun editingKeepsEveryCopyOfAChannel() {
        val list = listOf(ch("pl:1", "pl", "orf1", "ORF 1"), ch("pl:2", "pl", "orf1", "ORF 1"), ch("pl:3", "pl", "atv", "ATV"), ch("pl:4", "pl", "orf1", "ORF 1"))
        val tv = listOf("pl|orf1|ORF 1", "pl|orf1|ORF 1#2", "pl|orf1|ORF 1#3", "pl|atv|ATV")
        assertEquals(
            listOf("pl|atv|ATV", "pl|orf1|ORF 1", "pl|orf1|ORF 1#2", "pl|orf1|ORF 1#3"),
            IptvTvFavorites.reordered(list, tv, listOf(list[2], list[0], list[1], list[3])),
        )
    }

    @Test
    fun choosingAddsAtTheEndAndMovingChangesTheOrder() {
        val (a, b, c) = channels
        assertEquals(listOf(b, a, c), IptvFavoriteChoice.set(listOf(b), listOf(a, b, c), true))
        assertEquals(listOf(c), IptvFavoriteChoice.set(listOf(a, b, c), listOf(a, b), false))
        assertEquals(listOf(c, a, b), IptvFavoriteChoice.moveBy(listOf(a, b, c), setOf(c.key), -2))
    }

    @Test
    fun severalMarkedChannelsMoveTogether() {
        val (a, b, c) = channels
        val ends = setOf(a.key, c.key)
        assertEquals(listOf(a, c, b), IptvFavoriteChoice.moveBy(listOf(a, b, c), ends, 0))
        assertEquals(listOf(b, a, c), IptvFavoriteChoice.moveBy(listOf(a, b, c), ends, 99))
        assertEquals(listOf(b, c, a), IptvFavoriteChoice.moveBy(listOf(a, b, c), setOf(a.key), 9))
        assertEquals(listOf(a, c, b), IptvFavoriteChoice.moveTo(listOf(a, b, c), setOf(c.key), 2))
        assertEquals(listOf(b, c, a), IptvFavoriteChoice.moveTo(listOf(a, b, c), setOf(a.key), 67))
        val order = listOf("1", "2", "3", "4")
        assertEquals(setOf("2"), IptvFavoriteChoice.mark(order, setOf("1"), "1", "2", ctrl = false, shift = false))
        assertEquals(setOf("1", "3"), IptvFavoriteChoice.mark(order, setOf("1"), "1", "3", ctrl = true, shift = false))
        assertEquals(setOf("2", "3", "4"), IptvFavoriteChoice.mark(order, setOf("4"), "4", "2", ctrl = false, shift = true))
        assertEquals(emptySet(), IptvFavoriteChoice.mark(order, setOf("2"), "2", "2", ctrl = false, shift = false))
    }
}
