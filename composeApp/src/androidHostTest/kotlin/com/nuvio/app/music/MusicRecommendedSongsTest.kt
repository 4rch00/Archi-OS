package com.nuvio.app.music

import com.nuvio.app.music.engine.data.model.HomeShelf
import com.nuvio.app.music.engine.data.model.ShelfItem
import org.junit.Assert.assertEquals
import org.junit.Test

class MusicRecommendedSongsTest {
    private fun card(id: String, title: String, subtitle: String, playlistId: String? = null) =
        ShelfItem(title, subtitle, null, id, null, playlistId = playlistId)

    @Test
    fun mixesAreNotSongPicksAndTheArtistIsTheRealOne() {
        val shelf = HomeShelf(
            "Quick picks",
            listOf(
                card("a", "Malachiii", "Malachiii, Post Malone, Metro Boomin, and more", "RDTMAK5uy_x"),
                card("b", "Trophy", "Song • Leon Thomas", "RDAMVMb"),
                card("c", "O", "Omarion"),
                card("d", "Any", "112"),
                card("e", "Replay Mix", "DIMO REX, Leon Thomas, Drake, and more"),
                card("f", "All We Do", "Song • Trey Songz"),
            )
        )
        val songs = recommendedSongs(listOf(shelf), MusicCuration(), MusicBlockedTaste())
        assertEquals(listOf("b", "c", "d", "f"), songs.map { it.videoId })
        assertEquals("Leon Thomas", songs.first().artist)
        assertEquals("Trey Songz", songs.last().artist)
    }

    @Test
    fun aShelfOfOnlyMixesIsNotTheRecommendedShelf() {
        val mixes = HomeShelf(
            "Mixed for you",
            List(5) { card("m$it", "Mix $it", "A, B, and more", "RDEM$it") }
        )
        assertEquals(emptyList<String>(), recommendedSongs(listOf(mixes), MusicCuration(), MusicBlockedTaste()).map { it.videoId })
    }

    @Test
    fun aMixOrACompilationUploadIsNotASong() {
        fun song(title: String, artist: String) =
            com.nuvio.app.music.engine.data.model.Song("id", title, artist, null)
        assertEquals(true, song("Archive Mix", "Neckwav, Post Malone, Omarion, and more").isMixOrCompilation())
        assertEquals(true, song("Morgan Wallen Songs Playlist. Morgan Wallen", "Greatest Hits • @greatesthits9988").isMixOrCompilation())
        assertEquals(false, song("Bye Bye Bye", "*NSYNC").isMixOrCompilation())
        assertEquals(false, song("One of Them Ones", "Jimmy Brown, Rovv, & Sweet The Kid").isMixOrCompilation())
    }

    @Test
    fun newReleasesAndRecommendedGoUnderRecentlyPlayed() {
        val saved = listOf("hero", "recents", "recommended", "quick_picks", "most_played", "new_from_artists", "genres")
        assertEquals(
            listOf("hero", "recents", "new_from_artists", "recommended", "quick_picks", "most_played", "genres"),
            placeNewReleasesAndRecommendedUnderRecents(saved)
        )
    }

    @Test
    fun withoutRecentlyPlayedTheyGoUnderTheBanner() {
        val saved = listOf("service:a", "hero", "quick_picks", "recommended")
        assertEquals(
            listOf("service:a", "hero", "recommended", "quick_picks"),
            placeNewReleasesAndRecommendedUnderRecents(saved)
        )
    }

    @Test
    fun theDefaultOrderAlreadyHasThemThere() {
        val order = MusicHomeRow.defaultOrder.map { it.id }
        assertEquals(order, placeNewReleasesAndRecommendedUnderRecents(order))
        assertEquals(
            listOf(MusicHomeRow.HERO, MusicHomeRow.RECENTS, MusicHomeRow.NEW_FROM_ARTISTS, MusicHomeRow.RECOMMENDED),
            MusicHomeRow.defaultOrder.take(4)
        )
    }
}
