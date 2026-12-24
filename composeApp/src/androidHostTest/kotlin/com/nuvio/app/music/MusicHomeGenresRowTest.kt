package com.nuvio.app.music

import com.nuvio.app.music.engine.data.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicHomeGenresRowTest {
    private val legacyIds = MusicHomeRow.legacy.map { it.id }

    @Test
    fun aFreshProfileGetsTheGenresRowRightAfterBecauseYouListened() {
        val order = MusicHomeRow.defaultOrder

        assertEquals(order.indexOf(MusicHomeRow.BECAUSE) + 1, order.indexOf(MusicHomeRow.GENRES))
        assertEquals(order, migrateMusicHomeRows(emptyList(), emptySet(), null, hasStoredLayout = false).order)
    }

    @Test
    fun anExistingProfileKeepsItsLayoutAndGetsGenresAppended() {
        val result = migrateMusicHomeRows(
            savedOrder = legacyIds,
            savedHidden = emptySet(),
            savedKnown = legacyIds,
            hasStoredLayout = true,
        )

        assertEquals(legacyIds, result.order.map { it.id }.filter { it in legacyIds })
        assertEquals(MusicHomeRow.GENRES, result.order.last())
        assertFalse(MusicHomeRow.GENRES in result.hidden)
        assertTrue(MusicHomeRow.GENRES in result.known)
    }

    @Test
    fun aProfileThatHidGenresKeepsItHidden() {
        val result = migrateMusicHomeRows(
            savedOrder = legacyIds,
            savedHidden = listOf(MusicHomeRow.GENRES.id),
            savedKnown = legacyIds,
            hasStoredLayout = true,
        )

        assertTrue(MusicHomeRow.GENRES in result.hidden)
    }

    @Test
    fun theGenresRowIsDrawnOnlyWhenThereAreGenreRows() {
        assertFalse(MusicHomeContent().hasContent(MusicHomeRow.GENRES))

        val song = Song(videoId = "alpha", title = "Melody alpha", artist = "Ann", thumbnailUrl = null)
        val content = MusicHomeContent(
            curation = MusicCuration(
                genreRows = listOf(MusicCuratedGenre("Pop", isNew = false, tracks = listOf(song))),
            ),
        )
        assertTrue(content.hasContent(MusicHomeRow.GENRES))
    }

    @Test
    fun theGenresRowHasItsOwnStableId() {
        assertEquals("genres", MusicHomeRow.GENRES.id)
        assertEquals(MusicHomeRow.GENRES, MusicHomeRow.fromId("genres"))
    }
}
