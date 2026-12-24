package com.nuvio.app.music

import com.nuvio.app.music.engine.data.model.Song
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicCuratorTasteTest {
    private fun song(
        videoId: String,
        artist: String = "Artist",
        title: String = "Title $videoId"
    ) = Song(
        videoId = videoId,
        title = title,
        artist = artist,
        thumbnailUrl = null,
        durationText = "3:30"
    )

    private fun stored(videoId: String, artist: String) = StoredSong(
        videoId = videoId,
        title = "Title $videoId",
        artist = artist,
        durationText = "3:30"
    )

    @Test
    fun weightedOrderIsRepeatableForASeed() {
        val items = (1..10).toList()
        val first = MusicCurator.weightedOrder(items, { it.toDouble() }, Random(42))
        val second = MusicCurator.weightedOrder(items, { it.toDouble() }, Random(42))
        assertEquals(first, second)
        assertEquals(items.toSet(), first.toSet())
    }

    @Test
    fun heavierItemIsLikelierFirstButNotAlwaysFirst() {
        var heavyFirst = 0
        var lightFirst = 0
        for (seed in 0 until 2_000) {
            val order = MusicCurator.weightedOrder(listOf("heavy", "light"), {
                if (it == "heavy") 10.0 else 1.0
            }, Random(seed))
            if (order.first() == "heavy") heavyFirst++ else lightFirst++
        }
        // Expected share is 10/11, about 0.91.
        assertTrue(heavyFirst > 1_700)
        assertTrue(lightFirst > 0)
    }

    @Test
    fun rankWeightedKeepsEveryItemAndFavoursTheTop() {
        val ranked = (1..12).map { "r$it" }
        val firstOfTop = (0 until 1_000).count {
            MusicCurator.rankWeighted(ranked, Random(it)).first() == "r1"
        }
        assertEquals(ranked.toSet(), MusicCurator.rankWeighted(ranked, Random(3)).toSet())
        assertTrue(firstOfTop > 0)
        assertTrue(firstOfTop < 300)
    }

    @Test
    fun autoplayFallbackPrefersTheSeedsArtistsAndSkipsExcluded() {
        val seed = song("seed", artist = "Alpha")
        val library = listOf(
            song("a1", artist = "Alpha"),
            song("a2", artist = "Alpha"),
            song("b1", artist = "Beta"),
            song("g1", artist = "Gamma"),
            song("queued", artist = "Alpha"),
            song("seed", artist = "Alpha")
        )
        val recents = listOf(song("r1", artist = "Delta"), song("g2", artist = "Gamma"))
        val blocked = MusicBlockedTaste(artistKeys = setOf("gamma"))

        val picked = MusicCurator.fallbackCandidates(
            seedArtistKeys = setOf("alpha"),
            seedVideoId = "seed",
            library = library,
            recents = recents,
            blocked = blocked,
            exclude = setOf("queued"),
            random = Random(5)
        ).map { it.videoId }

        assertEquals(setOf("a1", "a2", "r1"), picked.toSet())
        assertEquals(setOf("a1", "a2"), picked.take(2).toSet())
    }

    @Test
    fun autoplayFallbackDropsVideosAndBlockedSongs() {
        val video = song("v1", artist = "Alpha", title = "Loop (Official Video)").copy(isVideo = true)
        val picked = MusicCurator.fallbackCandidates(
            seedArtistKeys = setOf("alpha"),
            seedVideoId = "seed",
            library = listOf(video, song("a1", artist = "Alpha")),
            recents = emptyList(),
            blocked = MusicBlockedTaste(songIds = setOf("a1")),
            exclude = emptySet(),
            random = Random(1)
        )
        assertTrue(picked.isEmpty())
    }

    @Test
    fun onboardingSeedComesFromPlaylistsWhenThereIsNoHistory() {
        val playlists = listOf(
            StoredPlaylist(id = "p", name = "Mix", songs = listOf(stored("p1", "Alpha")))
        )
        val taste = MusicCurator.buildTaste(
            liked = emptyList(),
            recents = emptyList(),
            playlists = playlists,
            blocked = MusicBlockedTaste.NONE
        )
        assertEquals(listOf("alpha"), taste.artists.map { it.key })
        assertEquals(listOf("p1"), taste.seeds.map { it.videoId })
    }

    @Test
    fun blockedSongsAndArtistsStayOffEveryTasteList() {
        val liked = listOf(song("x1", artist = "Alpha"), song("y1", artist = "Beta"))
        val taste = MusicCurator.buildTaste(
            liked = liked,
            recents = emptyList(),
            playlists = emptyList(),
            blocked = MusicBlockedTaste(songIds = setOf("x1"), artistKeys = setOf("beta"))
        )
        assertFalse(taste.artists.any { it.key == "beta" })
        val seedIds = taste.seeds.map { it.videoId }
        assertFalse(seedIds.contains("x1"))
        assertFalse(seedIds.contains("y1"))
        assertFalse(taste.ownByArtist.values.flatten().any { it.videoId == "x1" || it.videoId == "y1" })
    }

    @Test
    fun fingerprintCarriesTheCurationVersionAndBlocklist() {
        val plain = MusicCurator.buildTaste(emptyList(), emptyList(), emptyList(), MusicBlockedTaste.NONE)
        val blocked = MusicCurator.buildTaste(
            emptyList(), emptyList(), emptyList(), MusicBlockedTaste(songIds = setOf("s1"))
        )
        assertTrue(plain.fingerprint.startsWith("v${MusicCurator.CURATION_VERSION}:"))
        assertTrue(plain.fingerprint != blocked.fingerprint)
    }
}
