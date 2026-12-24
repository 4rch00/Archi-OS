package com.nuvio.app.music

import com.nuvio.app.music.engine.data.model.SearchFilter
import com.nuvio.app.music.engine.data.model.SearchResult
import com.nuvio.app.music.engine.data.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicRecentSearchesTest {
    private fun query(text: String, at: Long = 0L) = MusicRecentEntry(
        key = MusicRecentSearchesLogic.queryKey(text),
        kind = MusicRecentKind.QUERY,
        title = text,
        savedAt = at,
    )

    private fun song(id: String, title: String = id, artist: String = "Artist", album: String? = null) = Song(
        videoId = id,
        title = title,
        artist = artist,
        thumbnailUrl = null,
        albumName = album,
    )

    private fun songEntry(id: String) = MusicRecentEntry(
        key = MusicRecentSearchesLogic.songKey(id),
        kind = MusicRecentKind.SONG,
        title = id,
        song = song(id),
    )

    @Test
    fun newestEntryComesFirst() {
        var list = emptyList<MusicRecentEntry>()
        list = MusicRecentSearchesLogic.add(list, query("one"))
        list = MusicRecentSearchesLogic.add(list, query("two"))
        assertEquals(listOf("two", "one"), list.map { it.title })
    }

    @Test
    fun repeatedQueryMovesToTheTopIgnoringCaseAndSpacing() {
        var list = emptyList<MusicRecentEntry>()
        list = MusicRecentSearchesLogic.add(list, query("daft punk"))
        list = MusicRecentSearchesLogic.add(list, query("other"))
        list = MusicRecentSearchesLogic.add(list, query("Daft   Punk"))
        assertEquals(listOf("Daft   Punk", "other"), list.map { it.title })
    }

    @Test
    fun queriesAreCappedAtTwelve() {
        var list = emptyList<MusicRecentEntry>()
        for (i in 1..20) list = MusicRecentSearchesLogic.add(list, query("q$i"))
        assertEquals(MusicRecentSearchesLogic.MaxQueries, list.size)
        assertEquals("q20", list.first().title)
        assertEquals("q9", list.last().title)
    }

    @Test
    fun manyQueriesDoNotPushOutOpenedItems() {
        var list = listOf(songEntry("a"))
        for (i in 1..20) list = MusicRecentSearchesLogic.add(list, query("q$i"))
        assertTrue(list.any { it.kind == MusicRecentKind.SONG })
        assertEquals(MusicRecentSearchesLogic.MaxQueries + 1, list.size)
    }

    @Test
    fun removeDropsOneEntry() {
        var list = emptyList<MusicRecentEntry>()
        list = MusicRecentSearchesLogic.add(list, query("one"))
        list = MusicRecentSearchesLogic.add(list, query("two"))
        list = MusicRecentSearchesLogic.remove(list, MusicRecentSearchesLogic.queryKey("ONE"))
        assertEquals(listOf("two"), list.map { it.title })
    }

    @Test
    fun cleanQueryTrimsCollapsesAndRejectsBlank() {
        assertEquals("a b", MusicRecentSearchesLogic.cleanQuery("  a   b "))
        assertEquals(null, MusicRecentSearchesLogic.cleanQuery("   "))
        assertEquals(
            MusicRecentSearchesLogic.MaxQueryLength,
            MusicRecentSearchesLogic.cleanQuery("x".repeat(500))?.length
        )
    }

    @Test
    fun visibleShowsNewestFirstAndAtMostTwelve() {
        val entries = (1..15).map { query("q$it", at = it.toLong()) }
        val shown = MusicRecentSearchesLogic.visible(entries)
        assertEquals(MusicRecentSearchesLogic.MaxShown, shown.size)
        assertEquals("q15", shown.first().title)
    }

    @Test
    fun rankSongsNeedsEveryWordAndIgnoresAccents() {
        val songs = listOf(
            song("1", title = "Midnight City", artist = "Hollis"),
            song("2", title = "Café Del Mar", artist = "Energy"),
            song("3", title = "Something", artist = "Midnight Run"),
        )
        assertEquals(listOf("2"), MusicSearchScope.rankSongs(songs, "cafe del").map { it.videoId })
        assertEquals(listOf("1", "3"), MusicSearchScope.rankSongs(songs, "midnight").map { it.videoId })
        assertTrue(MusicSearchScope.rankSongs(songs, "midnight tokyo").isEmpty())
        assertTrue(MusicSearchScope.rankSongs(songs, "  ").isEmpty())
    }

    @Test
    fun rankSongsPutsExactAndPrefixTitlesFirst() {
        val songs = listOf(
            song("a", title = "Late Night Drive", artist = "Rae"),
            song("b", title = "Night", artist = "Rae"),
            song("c", title = "Night Drive", artist = "Rae"),
        )
        assertEquals(listOf("b", "c", "a"), MusicSearchScope.rankSongs(songs, "night").map { it.videoId })
    }

    @Test
    fun everywhereAsksEverySetUpSourceInOrderAndOneSourceAsksOnlyItself() {
        val available = listOf(
            MusicSearchSource.EVERYWHERE,
            MusicSearchSource.ONLINE,
            MusicSearchSource.ADDONS,
            MusicSearchSource.LIBRARY,
        )
        assertEquals(
            listOf(MusicSearchSource.LIBRARY, MusicSearchSource.ADDONS),
            MusicSearchScope.extraSources(MusicSearchSource.EVERYWHERE, available)
        )
        assertTrue(MusicSearchScope.extraSources(MusicSearchSource.ONLINE, available).isEmpty())
        assertEquals(
            listOf(MusicSearchSource.ADDONS),
            MusicSearchScope.extraSources(MusicSearchSource.ADDONS, available)
        )
        assertTrue(MusicSearchScope.extraSources(MusicSearchSource.NAVIDROME, available).isEmpty())
    }

    @Test
    fun onlyEverywhereAndOnlineUseTheOnlineCatalogAndOnlySongFiltersUseTheRest() {
        assertTrue(MusicSearchScope.usesOnline(MusicSearchSource.EVERYWHERE))
        assertTrue(MusicSearchScope.usesOnline(MusicSearchSource.ONLINE))
        assertTrue(!MusicSearchScope.usesOnline(MusicSearchSource.THIS_PHONE))
        assertTrue(MusicSearchScope.extraSourcesAnswer(SearchFilter.ALL))
        assertTrue(MusicSearchScope.extraSourcesAnswer(SearchFilter.SONGS))
        assertTrue(!MusicSearchScope.extraSourcesAnswer(SearchFilter.ALBUMS))
    }

    @Test
    fun mergeRowsPutsExtrasFirstAndDropsSongsTheOnlineRowsHave() {
        val online = listOf<SearchResult>(
            SearchResult.TopTrack(song("yt1")),
            SearchResult.Track(song("yt2")),
        )
        val extra = listOf<SearchResult>(
            SearchResult.Track(song("local1")),
            SearchResult.Track(song("yt2")),
        )
        val merged = MusicSearchScope.mergeRows(extra, online)
        assertEquals(3, merged.size)
        assertEquals("local1", (merged[0] as SearchResult.Track).song.videoId)
        assertTrue(merged[1] is SearchResult.TopTrack)
        assertEquals(online, MusicSearchScope.mergeRows(emptyList(), online))
    }

    @Test
    fun albumTileSubtitleDropsTheTypeWord() {
        assertEquals("Nova Lane · 2024", MusicSearchScope.albumTileSubtitle("Album • Nova Lane • 2024"))
        assertEquals("Nova Lane", MusicSearchScope.albumTileSubtitle("Nova Lane"))
        assertEquals("Wren", MusicSearchScope.albumTileSubtitle("EP • Wren"))
    }
}
