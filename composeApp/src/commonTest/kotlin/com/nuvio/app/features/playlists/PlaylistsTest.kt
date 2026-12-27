package com.nuvio.app.features.playlists

import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.stableKey
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PlaylistsTest {
    private fun film(id: String, type: String = "movie") = MetaPreview(id = id, type = type, name = id)
    private fun Playlist.ids() = items.map { it.id }
    private val list = Playlist("1", "Test").with(listOf("a", "b", "c", "d").map { film(it) })

    @Test
    fun aTitleIsInAPlaylistOnlyOnce() {
        assertEquals(listOf("a", "b", "c", "d", "e"), list.with(listOf(film("b"), film("e"))).ids())
        assertTrue(film("a") in list)
    }

    @Test
    fun severalMarkedTitlesMoveTogether() {
        val marked = setOf(film("c").stableKey(), film("d").stableKey())
        assertEquals(listOf("a", "c", "d", "b"), list.moved(marked, -1).ids())
        assertEquals(listOf("c", "d", "a", "b"), list.moved(marked, -1).moved(marked, -1).moved(marked, -1).ids())
        assertEquals(list.ids(), list.moved(marked, 1).ids())
        assertEquals(listOf("a", "b"), list.without(marked).ids())
    }

    @Test
    fun theWheelBringsOnlyWhatIsWanted() {
        val pool = listOf(film("a"), film("a"), film("b"), film("s", "series"), film("tv", "channel"))
        assertEquals(setOf("a", "b"), spinWheel(pool, WheelKind.FILMS, 10, { false }, Random(1)).map { it.id }.toSet())
        assertEquals(listOf("s"), spinWheel(pool, WheelKind.SERIES, 10, { false }, Random(1)).map { it.id })
        assertEquals(1, spinWheel(pool, WheelKind.BOTH, 1, { false }, Random(1)).size)
        assertEquals(listOf("b"), spinWheel(pool, WheelKind.FILMS, 10, { it.id == "a" }, Random(1)).map { it.id })
    }
}
