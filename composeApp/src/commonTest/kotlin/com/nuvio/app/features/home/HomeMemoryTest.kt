package com.nuvio.app.features.home

import kotlin.test.Test
import kotlin.test.assertEquals

class HomeMemoryTest {
    @Test
    fun theLastStartPageComesBackAsItWas() {
        val title = MetaPreview(
            id = "tt1",
            type = "series",
            name = "Kottan ermittelt",
            poster = "https://example.org/a.jpg",
            posterShape = PosterShape.Landscape,
            popularity = Double.NaN,
            genres = listOf("Krimi"),
        )
        val home = RememberedHome(
            rows = listOf(RememberedRow("a:series:top", listOf(title), availableItemCount = 100, hasMore = true)),
            hero = listOf(title),
        )

        assertEquals(home, HomeMemory.decode(HomeMemory.encode(home)))
    }

    @Test
    fun onlyTheBeginningOfLongRowsIsKept() {
        val items = List(80) { MetaPreview(id = "$it", type = "movie", name = "$it") }
        val home = HomeMemory.decode(HomeMemory.encode(RememberedHome(listOf(RememberedRow("a", items, 80, false)))))

        assertEquals(items.take(24), home.rows.single().items)
    }
}
