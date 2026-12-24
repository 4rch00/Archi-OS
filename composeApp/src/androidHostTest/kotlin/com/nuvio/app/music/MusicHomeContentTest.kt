package com.nuvio.app.music

import com.nuvio.app.music.engine.data.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicHomeContentTest {
    private fun song(
        id: String,
        title: String = "Song $id",
        artist: String = "Artist",
        thumb: String? = "https://img/$id",
        video: Boolean = false,
    ) = Song(videoId = id, title = title, artist = artist, thumbnailUrl = thumb, isVideo = video)

    private fun songs(count: Int, prefix: String = "s", artist: String = "Artist") =
        (1..count).map { song("$prefix$it", artist = artist) }

    private fun listen(id: String, plays: Int, last: Long = 0L, title: String = "Track $id") =
        MusicTrackListen(videoId = id, title = title, artist = "Artist", plays = plays, lastPlayedMs = last)

    private fun mix(id: String, anchor: String, own: Int, others: Int) = MusicCuratedMix(
        id = id,
        name = "Daily Mix",
        artists = listOf(anchor, "Someone Else"),
        tracks = (1..own).map { song("$id-own$it", artist = anchor) } +
            (1..others).map { song("$id-other$it", artist = "Other $it") }
    )

    private fun release(browseId: String, video: String? = null) = MusicRelease(
        title = "Album $browseId",
        artist = "Artist",
        year = 2026,
        thumbnailUrl = "https://img/$browseId",
        browseId = browseId,
        videoId = video
    )

    // ---- Banner slides ---------------------------------------------------------------------

    @Test
    fun slidesFollowTheFixedOrderAndSkipWhatIsEmpty() {
        val curation = MusicCuration(
            onRepeat = listOf(song("rep1"), song("rep2")),
            releaseRadar = listOf(release("MPREb_new", video = "vid1")),
            dailyMixes = listOf(mix("daily-1", "Anchor", own = 3, others = 6)),
        )
        val slides = buildMusicHomeHeroSlides(recent = listOf(song("recent1")), curation = curation)

        assertEquals(
            listOf(
                MusicHomeHeroKind.ON_REPEAT,
                MusicHomeHeroKind.JUMP_BACK_IN,
                MusicHomeHeroKind.NEW_FROM_ARTIST,
                MusicHomeHeroKind.YOUR_MIX,
            ),
            slides.map { it.kind }
        )
        assertEquals(listOf("rep1", "rep2"), slides[0].queue.map { it.videoId })
        assertEquals("Song recent1", slides[1].title)
    }

    @Test
    fun noDataGivesNoSlides() {
        assertTrue(buildMusicHomeHeroSlides(emptyList(), MusicCuration()).isEmpty())
    }

    @Test
    fun aKindSwitchedOffLeavesTheBanner() {
        val curation = MusicCuration(onRepeat = listOf(song("rep1")))
        val slides = buildMusicHomeHeroSlides(
            recent = listOf(song("recent1")),
            curation = curation,
            kindsOff = setOf(MusicHomeHeroKind.ON_REPEAT)
        )
        assertEquals(listOf(MusicHomeHeroKind.JUMP_BACK_IN), slides.map { it.kind })
    }

    @Test
    fun theSameSongDoesNotLeadTwoSlides() {
        val shared = song("same")
        val curation = MusicCuration(onRepeat = listOf(shared, song("rep2")))
        val slides = buildMusicHomeHeroSlides(recent = listOf(shared, song("recent2")), curation = curation)
        assertEquals(listOf(MusicHomeHeroKind.ON_REPEAT), slides.map { it.kind })
    }

    @Test
    fun aSongWithoutTitleOrIdIsNotALead() {
        val curation = MusicCuration(onRepeat = listOf(song("x", title = " "), song("rep2")))
        val slides = buildMusicHomeHeroSlides(emptyList(), curation)
        assertEquals("rep2", slides.single().queue.first().videoId)
    }

    @Test
    fun aReleaseWithoutAVideoOnlyOpens() {
        val curation = MusicCuration(releaseRadar = listOf(release("MPREb_a")))
        val slide = buildMusicHomeHeroSlides(emptyList(), curation).single()
        assertEquals(MusicHomeHeroKind.NEW_FROM_ARTIST, slide.kind)
        assertTrue(slide.queue.isEmpty())
        assertEquals("MPREb_a", slide.open?.browseId)
    }

    @Test
    fun aReleaseWithAVideoPlaysAndOpens() {
        val curation = MusicCuration(releaseRadar = listOf(release("MPREb_a", video = "vidA")))
        val slide = buildMusicHomeHeroSlides(emptyList(), curation).single()
        assertEquals(listOf("vidA"), slide.queue.map { it.videoId })
        assertNotNull(slide.open)
    }

    @Test
    fun theMixSlideTakesTheFirstDailyMixThenDiscoverWeekly() {
        val daily = MusicCuration(
            dailyMixes = listOf(
                MusicCuratedMix("daily-1", "Daily Mix 1", emptyList(), emptyList()),
                mix("daily-2", "Anchor", 2, 5)
            )
        )
        val dailySlide = buildMusicHomeHeroSlides(emptyList(), daily).single()
        assertEquals(2, dailySlide.mixNumber)
        assertFalse(dailySlide.discoverWeekly)

        val weekly = MusicCuration(discoverWeekly = mix("discover-weekly-1", "Anchor", 2, 5))
        val weeklySlide = buildMusicHomeHeroSlides(emptyList(), weekly).single()
        assertNull(weeklySlide.mixNumber)
        assertTrue(weeklySlide.discoverWeekly)
    }

    // ---- Auto advance ----------------------------------------------------------------------

    @Test
    fun nextIndexWrapsAroundAndHandlesOneSlide() {
        assertEquals(1, nextHeroIndex(0, 3))
        assertEquals(2, nextHeroIndex(1, 3))
        assertEquals(0, nextHeroIndex(2, 3))
        assertEquals(0, nextHeroIndex(0, 1))
        assertEquals(0, nextHeroIndex(5, 0))
        assertEquals(0, nextHeroIndex(9, 3))
    }

    @Test
    fun clampKeepsTheIndexInRange() {
        assertEquals(0, clampHeroIndex(-2, 3))
        assertEquals(2, clampHeroIndex(7, 3))
        assertEquals(0, clampHeroIndex(4, 0))
    }

    @Test
    fun theBannerTurnsOnlyWithSeveralSlidesMotionOnAndNotPaused() {
        assertTrue(heroAutoAdvances(count = 3, motionScale = 1f, paused = false))
        assertFalse(heroAutoAdvances(count = 1, motionScale = 1f, paused = false))
        assertFalse(heroAutoAdvances(count = 3, motionScale = 0f, paused = false))
        assertFalse(heroAutoAdvances(count = 3, motionScale = 1f, paused = true))
    }

    @Test
    fun theBannerPausesForTouchBackgroundOffScreenAndScrolling() {
        assertFalse(heroPaused(touching = false, resumed = true, onScreen = true, listScrolling = false))
        assertTrue(heroPaused(touching = true, resumed = true, onScreen = true, listScrolling = false))
        assertTrue(heroPaused(touching = false, resumed = false, onScreen = true, listScrolling = false))
        assertTrue(heroPaused(touching = false, resumed = true, onScreen = false, listScrolling = false))
        assertTrue(heroPaused(touching = false, resumed = true, onScreen = true, listScrolling = true))
    }

    // ---- Pages and ranks -------------------------------------------------------------------

    @Test
    fun listsSplitIntoPagesOfThreeWithRanksCountingOn() {
        val pages = musicHomePages((1..7).toList())
        assertEquals(listOf(listOf(1, 2, 3), listOf(4, 5, 6), listOf(7)), pages.map { it.items })
        assertEquals(listOf(1, 4, 7), pages.map { it.firstRank })
        assertEquals(5, pages[1].rankOf(1))
        assertEquals(6, pages[1].rankOf(2))
    }

    @Test
    fun pagingStopsAtTheMostSongsAndHandlesEmpty() {
        val pages = musicHomePages((1..40).toList())
        assertEquals(6, pages.size)
        assertEquals(18, pages.sumOf { it.items.size })
        assertTrue(musicHomePages(emptyList<Int>()).isEmpty())
        assertTrue(musicHomePages(listOf(1, 2), pageSize = 0).isEmpty())
    }

    // ---- Most played and history -----------------------------------------------------------

    @Test
    fun mostPlayedRanksByPlaysThenByWhatWasHeardLast() {
        val listens = listOf(
            listen("aaaaaaaaaaa", plays = 5, last = 10),
            listen("bbbbbbbbbbb", plays = 9, last = 5),
            listen("ccccccccccc", plays = 5, last = 20),
            listen("ddddddddddd", plays = 1, last = 99),
        )
        val result = mostPlayedSongs(listens, emptyMap())
        assertEquals(listOf("bbbbbbbbbbb", "ccccccccccc", "aaaaaaaaaaa"), result.map { it.videoId })
    }

    @Test
    fun mostPlayedNeedsThreeSongsHeardTwiceOrMore() {
        val two = listOf(listen("a", 4), listen("b", 3), listen("c", 1))
        assertTrue(mostPlayedSongs(two, emptyMap()).isEmpty())
        assertTrue(mostPlayedSongs(emptyList(), emptyMap()).isEmpty())
    }

    @Test
    fun listenedSongsTakeTheLibraryCoverOrAYoutubeThumbnail() {
        val known = knownHomeSongs(listOf(song("lib", thumb = "https://library/cover")))
        val listens = listOf(
            listen("lib", 4),
            listen("abcdefghijk", 3),
            listen("/storage/music/file.mp3", 2),
        )
        val result = mostPlayedSongs(listens, known)
        assertEquals("https://library/cover", result[0].thumbnailUrl)
        assertEquals("https://i.ytimg.com/vi/abcdefghijk/hqdefault.jpg", result[1].thumbnailUrl)
        assertNull(result[2].thumbnailUrl)
    }

    @Test
    fun knownSongsKeepTheFirstOneSeen() {
        val known = knownHomeSongs(
            listOf(song("x", thumb = "first")),
            listOf(song("x", thumb = "second"), song(" ", thumb = "blank"))
        )
        assertEquals(1, known.size)
        assertEquals("first", known.getValue("x").thumbnailUrl)
    }

    @Test
    fun historyIsNewestFirstAndSkipsSongsWithNoTime() {
        val listens = listOf(
            listen("a", 1, last = 100),
            listen("b", 1, last = 300),
            listen("c", 1, last = 200),
            listen("d", 1, last = 0),
        )
        assertEquals(listOf("b", "c", "a"), historySongs(listens, emptyMap()).map { it.videoId })
    }

    @Test
    fun historyNeedsThreeSongs() {
        assertTrue(historySongs(listOf(listen("a", 1, 5), listen("b", 1, 6)), emptyMap()).isEmpty())
    }

    // ---- Sections from the curation --------------------------------------------------------

    @Test
    fun moreLikeLeavesOutTheAnchorsOwnSongs() {
        val sections = moreLikeSections(listOf(mix("daily-1", "Anchor", own = 3, others = 6)))
        val section = sections.single()
        assertEquals("Anchor", section.artist)
        assertEquals(6, section.songs.size)
        assertTrue(section.songs.none { it.artist == "Anchor" })
        assertEquals("https://img/daily-1-own1", section.avatarUrl)
    }

    @Test
    fun moreLikeNeedsFourOtherSongsAndStopsAtTwoSections() {
        val tooFew = mix("daily-1", "Anchor", own = 5, others = 3)
        assertTrue(moreLikeSections(listOf(tooFew)).isEmpty())

        val three = (1..3).map { mix("daily-$it", "Anchor $it", own = 2, others = 5) }
        assertEquals(2, moreLikeSections(three).size)
    }

    @Test
    fun moreLikeSkipsASecondMixForTheSameArtist() {
        val sections = moreLikeSections(
            listOf(mix("daily-1", "Anchor", 2, 5), mix("daily-2", "ANCHOR", 2, 5))
        )
        assertEquals(1, sections.size)
    }

    @Test
    fun liveShowsKeepOnlyLivePerformanceVideos() {
        val videos = listOf(
            song("v1", title = "Artist - Song (Live at Wembley)", video = true),
            song("v2", title = "Artist - Song (Official Video)", video = true),
            song("v3", title = "Tiny Desk Concert", video = true),
            song("v4", title = "Unplugged session", video = true),
            song("v5", title = "Live Forever", video = false),
        )
        assertEquals(listOf("v1", "v3", "v4"), liveShowSongs(videos).map { it.videoId })
    }

    @Test
    fun liveShowsNeedThree() {
        val videos = listOf(
            song("v1", title = "Song (Live)", video = true),
            song("v2", title = "Other (Live)", video = true),
        )
        assertTrue(liveShowSongs(videos).isEmpty())
    }

    @Test
    fun newReleasesDropBlankAndRepeatedOnes() {
        val list = listOf(release("a"), release("a"), release("b").copy(title = " "), release("c"))
        assertEquals(listOf("a", "c"), newReleases(list).map { it.browseId })
    }

    @Test
    fun theArtistListNeedsThreeArtistsAndWorksWithoutSongs() {
        fun artist(id: String) = MusicRelatedArtist(name = "Artist $id", browseId = id, thumbnailUrl = null)
        assertNull(artistListCard(listOf(artist("1"), artist("2")), null))

        val card = artistListCard(listOf(artist("1"), artist("2"), artist("3")), null)
        assertNotNull(card)
        assertEquals(3, card!!.artists.size)
        assertTrue(card.songs.isEmpty())

        val withSongs = artistListCard(
            listOf(artist("1"), artist("2"), artist("3")),
            mix("discover-weekly-1", "Anchor", 4, 4)
        )
        assertEquals(8, withSongs!!.songs.size)
    }

    // ---- Which rows show -------------------------------------------------------------------

    private fun contentWith(
        recents: List<Song> = emptyList(),
        likedTile: Boolean = false,
        curation: MusicCuration = MusicCuration(),
        listens: List<MusicTrackListen> = emptyList(),
        playlists: Int = 0,
        geminiTracks: Int = 0,
        kindsOff: Set<MusicHomeHeroKind> = emptySet(),
    ) = buildMusicHomeContent(
        recents = recents,
        likedTile = likedTile,
        playlistCount = playlists,
        geminiTrackCount = geminiTracks,
        geminiAlbumCount = 0,
        curation = curation,
        listens = listens,
        known = emptyMap(),
        heroKindsOff = kindsOff,
    )

    @Test
    fun anEmptyHomeShowsNoRowAtAll() {
        val content = contentWith()
        MusicHomeRow.entries.forEach { row ->
            assertFalse("${row.id} should be hidden", content.hasContent(row))
        }
    }

    @Test
    fun recentlyPlayedStaysForTheLikedTileEvenWithNoRecents() {
        assertTrue(contentWith(likedTile = true).hasContent(MusicHomeRow.RECENTS))
        assertFalse(contentWith().hasContent(MusicHomeRow.RECENTS))
    }

    @Test
    fun eachRowAppearsOnlyWhenItsOwnDataExists() {
        val curation = MusicCuration(
            quickPicks = songs(3),
            onRepeat = songs(2, "r"),
            releaseRadar = listOf(release("a")),
        )
        val content = contentWith(
            recents = songs(2, "rc"),
            curation = curation,
            playlists = 1,
            listens = listOf(listen("a", 3, 10), listen("b", 3, 20), listen("c", 3, 30)),
        )
        assertTrue(content.hasContent(MusicHomeRow.RECENTS))
        assertTrue(content.hasContent(MusicHomeRow.PLAYLISTS))
        assertTrue(content.hasContent(MusicHomeRow.QUICK_PICKS))
        assertTrue(content.hasContent(MusicHomeRow.ON_REPEAT))
        assertTrue(content.hasContent(MusicHomeRow.NEW_FROM_ARTISTS))
        assertTrue(content.hasContent(MusicHomeRow.MOST_PLAYED))
        assertTrue(content.hasContent(MusicHomeRow.HISTORY))
        assertTrue(content.hasContent(MusicHomeRow.HERO))
        assertFalse(content.hasContent(MusicHomeRow.DAILY_MIXES))
        assertFalse(content.hasContent(MusicHomeRow.MUSIC_VIDEOS))
        assertFalse(content.hasContent(MusicHomeRow.BECAUSE))
        assertFalse(content.hasContent(MusicHomeRow.FORGOTTEN))
        assertFalse(content.hasContent(MusicHomeRow.GEMINI_TRACKS))
        assertFalse(content.hasContent(MusicHomeRow.MORE_LIKE))
        assertFalse(content.hasContent(MusicHomeRow.LIVE_SHOWS))
        assertFalse(content.hasContent(MusicHomeRow.ARTIST_LIST))
    }

    @Test
    fun visibleRowsDropHiddenEmptyAndHeroRowsAndKeepTheOrder() {
        val content = contentWith(
            recents = songs(2),
            curation = MusicCuration(quickPicks = songs(3), forgotten = songs(2, "f")),
        )
        val config = MusicHomeRowConfig(
            order = listOf(
                MusicHomeRow.HERO, MusicHomeRow.FORGOTTEN, MusicHomeRow.RECENTS,
                MusicHomeRow.QUICK_PICKS, MusicHomeRow.ON_REPEAT, MusicHomeRow.MOST_PLAYED
            ),
            hidden = setOf(MusicHomeRow.QUICK_PICKS),
        )
        val ids = visibleMusicHomeRows(config, content).map { it.id }
        assertEquals(listOf("forgotten", "recents"), ids)
    }

    @Test
    fun serviceShelvesStayInTheListNextToPersonalRows() {
        val shelf = MusicServiceHomeRow(id = "service:navidrome", title = "Navidrome")
        val config = MusicHomeRowConfig(
            order = listOf(MusicHomeRow.RECENTS),
            serviceShelves = listOf(shelf),
            serviceShelfOrder = listOf(shelf.id),
            rowOrder = listOf(shelf.id, "recents"),
        )
        val ids = visibleMusicHomeRows(config, contentWith(recents = songs(1))).map { it.id }
        assertEquals(listOf("service:navidrome", "recents"), ids)
    }

    @Test
    fun theBannerIsShownOnlyWhenItIsOnAndHasSlides() {
        val withSlides = contentWith(recents = songs(1))
        assertTrue(musicHomeHeroShown(MusicHomeRowConfig(), withSlides))
        assertFalse(musicHomeHeroShown(MusicHomeRowConfig(hidden = setOf(MusicHomeRow.HERO)), withSlides))
        assertFalse(musicHomeHeroShown(MusicHomeRowConfig(), contentWith()))
        // Every kind off means no slides, so no banner.
        val allOff = contentWith(recents = songs(1), kindsOff = MusicHomeHeroKind.entries.toSet())
        assertFalse(musicHomeHeroShown(MusicHomeRowConfig(), allOff))
    }
}
