package com.nuvio.tv.core.curio.engine

import com.nuvio.tv.core.tracking.TrackingMediaKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** How a Curio title key becomes the reference the other trackers rate against. */
class CurioTrackerRatingsTest {

    @Test
    fun anImdbMovieKeyBecomesAMovieReferenceWithThatId() {
        val media = assertNotNull(curioMediaReference("movie:tt0133093"))
        assertEquals(TrackingMediaKind.MOVIE, media.kind)
        assertEquals("tt0133093", media.ids.imdb)
    }

    @Test
    fun aTmdbSeriesKeyBecomesAShowReferenceWithTheTmdbId() {
        val media = assertNotNull(curioMediaReference("series:tmdb:1396"))
        assertEquals(TrackingMediaKind.SHOW, media.kind)
        assertEquals(1396L, media.ids.tmdb)
    }

    @Test
    fun aKeyWithNoUsableIdGivesNothingToSend() {
        assertNull(curioMediaReference("movie:something-else"))
        assertNull(curioMediaReference("tmdb:1396"))
        assertNull(curioMediaReference("series:tmdb:abc"))
    }

    @Test
    fun theStarsSentToOtherTrackersAreTheSameAsTheOnesSentToTrakt() {
        assertEquals(9, TraktRatingMap.toTrakt(com.nuvio.tv.core.curio.contract.CurioRating.Loved))
        assertEquals(7, TraktRatingMap.toTrakt(com.nuvio.tv.core.curio.contract.CurioRating.Liked))
        assertEquals(3, TraktRatingMap.toTrakt(com.nuvio.tv.core.curio.contract.CurioRating.NotForMe))
    }
}
