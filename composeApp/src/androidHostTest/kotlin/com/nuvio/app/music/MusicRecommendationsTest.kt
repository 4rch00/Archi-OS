package com.nuvio.app.music

import androidx.compose.ui.geometry.Size
import com.nuvio.app.music.engine.data.innertube.InnertubeParser
import com.nuvio.app.music.engine.data.model.Song
import kotlin.random.Random
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicRecommendationsTest {
    private val day = 86_400_000L
    private val words = listOf("amber", "birch", "cedar", "delta", "ember", "fjord", "grove", "haven", "ivory", "jolly", "karma", "lotus")
    private fun song(id: String, artist: String = "Artist $id", title: String = id, video: Boolean = false) =
        Song(videoId = id, title = title, artist = artist, thumbnailUrl = "https://x/$id", durationText = "3:30", isVideo = video)

    @Test
    fun aSquareSlotShowsOnlyTheCoverInsideABarredFrame() {
        val scale = BarredFrameCrop.computeScaleFactor(Size(480f, 360f), Size(270f, 270f))
        assertEquals(1f, scale.scaleX, 0.001f)
        // a wide slot still shows the whole 16:9 picture
        assertEquals(1f, BarredFrameCrop.computeScaleFactor(Size(480f, 360f), Size(480f, 270f)).scaleX, 0.001f)
        assertTrue("https://i.ytimg.com/vi/abc/hqdefault.jpg?x=1".isBarredVideoFrame())
        assertTrue("https://i.ytimg.com/vi/abc/sddefault.jpg".isBarredVideoFrame())
        assertFalse("https://i.ytimg.com/vi/abc/maxresdefault.jpg".isBarredVideoFrame())
        assertFalse("https://i.ytimg.com/vi/abc/mqdefault.jpg".isBarredVideoFrame())
        assertFalse("https://yt3.googleusercontent.com/abc=w480-h480".isBarredVideoFrame())
    }

    @Test
    fun recentPlaysOutweighOldOnes() {
        val now = 1_000 * day
        val fresh = MusicCurator.playWeight(List(3) { now - day }, 0, now - day, now)
        val old = MusicCurator.playWeight(List(6) { now - 60 * day }, 0, now - 60 * day, now)
        assertTrue(fresh > old)
        assertEquals(0.0, MusicCurator.playWeight(listOf(now - 91 * day), 0, now - 91 * day, now), 0.0001)
    }

    @Test
    fun aPileOfLikesDoesNotGrowPastItsCap() {
        fun liked(count: Int) = List(count) { song("l$it", artist = "Pile") }
        fun weight(count: Int) = MusicCurator.buildTaste(liked(count), emptyList(), emptyList(), MusicBlockedTaste.NONE).artists.first().weight
        assertEquals(weight(10), weight(200), 0.0001)
    }

    @Test
    fun aLikedSongWithTheVideoMarkStillCountsUnlessItsTitleSaysVideo() {
        val taste = MusicCurator.buildTaste(
            listOf(song("a", video = true), song("b", title = "Loop (Official Video)", video = true)),
            emptyList(), emptyList(), MusicBlockedTaste.NONE
        )
        assertEquals(setOf("a"), taste.ownByArtist.values.flatten().map { it.videoId }.toSet())
    }

    @Test
    fun aRowIsMostlyNewWithAFewKnownSongs() {
        val pool = words.map { song(it) }
        val heard = words.takeLast(6).toSet()
        val row = MusicCurator.freshWithFamiliar(pool, heard, 8, 2, HashSet(), Random(4))
        assertEquals(2, row.count { it.videoId in heard })
        assertEquals(6, row.count { it.videoId !in heard })
        assertFalse(row.first().videoId in heard)
    }

    @Test
    fun autoplayLeavesOutWhatIsQueuedBlockedOrAVideo() {
        val radio = words.map { song(it) } + song("clip", video = true)
        val picks = MusicCurator.autoplayPicks(
            radio, queue = listOf(song("amber")), recent = setOf("birch"), blocked = MusicBlockedTaste(songIds = setOf("cedar"))
        ).map { it.videoId }
        assertEquals("delta", picks.first())
        assertEquals("birch", picks.last())
        assertFalse(picks.any { it in setOf("amber", "cedar", "clip") })
    }

    @Test
    fun aFavouriteIsNotDroppedForAFewSkips() {
        val skips = List(3) { MusicSkipEvent("s$it", listOf("fav", "other"), 0L) }
        assertEquals(setOf("other"), MusicTasteSignals.avoidedArtistKeys(skips, 3, mapOf("fav" to 12, "other" to 1)))
    }

    @Test
    fun homeGrowsAgainAfterSkipsOrPlaysButNotForEveryLike() {
        fun moved(now: String = "v4:0:x", ageMin: Long = 5, skips: Int = 0, plays: Int = 0) =
            MusicCurator.tasteMoved("v4:0:a", now, false, ageMin * 60_000L, skips, plays)
        assertFalse(moved())
        assertTrue(moved(skips = 2))
        assertTrue(moved(plays = 4))
        assertFalse(moved(ageMin = 0, plays = 4))
        assertTrue(moved(ageMin = 31))
        assertFalse(moved(now = "v4:0:a", ageMin = 31))
        assertTrue("a new do-not-recommend shows at once", moved(now = "v4:9:a", ageMin = 0))
    }

    @Test
    fun becauseSlidesAreDealtOutBetweenTheOthers() {
        val curation = MusicCuration(
            onRepeat = listOf(song("rep")),
            moreLike = listOf(
                MusicHomeMoreLike("One", "https://x/one", listOf(song("rep"), song("m1"), song("m2"))),
                MusicHomeMoreLike("Two", null, listOf(song("m3"))),
            ),
            because = listOf(MusicCuratedFeed("Tune", listOf(song("b1")), "https://x/tune")),
        )
        val slides = buildMusicHomeHeroSlides(listOf(song("last")), curation)
        assertEquals(listOf("m1", "rep", "m3", "last", "b1"), slides.map { it.queue.first().videoId })
        assertEquals("One", slides.first().reason)
        assertTrue(slides.first().reasonIsArtist)
        assertFalse(slides.last().reasonIsArtist)
        assertTrue(buildMusicHomeHeroSlides(emptyList(), curation, setOf(MusicHomeHeroKind.BECAUSE)).none { it.reason.isNotBlank() })
    }

    @Test
    fun moreLikeRowsSurviveTheCache() {
        val saved = MusicCuration(moreLike = listOf(MusicHomeMoreLike("One", "https://x/one", listOf(song("m1")))))
        val back = MusicCurator.decodeCache(MusicCurator.encodeCache(saved))!!
        assertEquals("One", back.moreLike.single().artist)
        assertEquals("https://x/one", back.moreLike.single().avatarUrl)
        assertEquals("m1", back.moreLike.single().songs.single().videoId)
    }

    @Test
    fun theRelatedTabIsFoundByItsId() {
        fun tab(id: String) = """{"tabRenderer":{"endpoint":{"browseEndpoint":{"browseId":"$id"}}}}"""
        val next = """{"contents":{"singleColumnMusicWatchNextResultsRenderer":{"tabbedRenderer":{"watchNextTabbedResultsRenderer":
            {"tabs":[{"tabRenderer":{}},${tab("MPLYt_1")},${tab("MPTRt_1")}]}}}}}"""
        assertEquals("MPTRt_1", InnertubeParser.parseRelatedBrowseId(Json.parseToJsonElement(next).jsonObject))
    }
}
