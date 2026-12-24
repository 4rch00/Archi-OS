package com.nuvio.app.music

import android.content.Context
import com.nuvio.app.music.engine.data.model.SearchFilter
import com.nuvio.app.music.engine.data.model.SearchResult
import com.nuvio.app.music.engine.data.model.Song
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.text.Normalizer
import java.util.Locale

/**
 * Where a search looks. [EVERYWHERE] asks every source that is set up; the others ask just one.
 *
 * Online is the music catalog the search always used. The rest only exist when they are set up:
 * the library needs a liked song or a playlist, This phone needs storage access or a download,
 * Navidrome and WebDAV need a connected server and Addons needs one that is switched on.
 */
enum class MusicSearchSource {
    EVERYWHERE,
    ONLINE,
    LIBRARY,
    THIS_PHONE,
    NAVIDROME,
    WEBDAV,
    ADDONS,
}

/** How many of each kind a Navidrome search asks the server for. 0 skips that kind. */
internal data class NavidromeSearchCounts(val songs: Int, val albums: Int, val artists: Int)

/** Pure helpers for scoping a search, so they can be tested without a device. */
internal object MusicSearchScope {
    /** Matches kept from each local source when the search runs on Everywhere. */
    const val EverywhereLimit = 4

    /** Matches kept from one source when the search is scoped to it. */
    const val ScopedLimit = 40

    /** The order extra sources show their rows in: what the user owns first. */
    val extraOrder = listOf(
        MusicSearchSource.LIBRARY,
        MusicSearchSource.THIS_PHONE,
        MusicSearchSource.NAVIDROME,
        MusicSearchSource.WEBDAV,
        MusicSearchSource.ADDONS,
    )

    /** Whether the online catalog answers this scope. */
    fun usesOnline(source: MusicSearchSource): Boolean =
        source == MusicSearchSource.EVERYWHERE || source == MusicSearchSource.ONLINE

    /** The sources other than the online catalog that [selected] asks, limited to those that are [available]. */
    fun extraSources(
        selected: MusicSearchSource,
        available: List<MusicSearchSource>,
    ): List<MusicSearchSource> = when (selected) {
        MusicSearchSource.EVERYWHERE -> extraOrder.filter { it in available }
        MusicSearchSource.ONLINE -> emptyList()
        else -> if (selected in available) listOf(selected) else emptyList()
    }

    /** Most extra sources only return songs, so for them the album, artist and playlist filters have nothing. */
    fun extraSourcesAnswer(filter: SearchFilter): Boolean =
        filter == SearchFilter.ALL || filter == SearchFilter.SONGS

    /**
     * Whether the extra source [source] has rows for [filter]. Navidrome also has albums and artists;
     * every other extra source has songs only. The online catalog is not an extra source.
     */
    fun extraSourceAnswers(source: MusicSearchSource, filter: SearchFilter): Boolean = when (source) {
        MusicSearchSource.NAVIDROME ->
            filter == SearchFilter.ALL || filter == SearchFilter.SONGS ||
                filter == SearchFilter.ALBUMS || filter == SearchFilter.ARTISTS
        MusicSearchSource.LIBRARY,
        MusicSearchSource.THIS_PHONE,
        MusicSearchSource.WEBDAV,
        MusicSearchSource.ADDONS -> extraSourcesAnswer(filter)
        MusicSearchSource.EVERYWHERE, MusicSearchSource.ONLINE -> false
    }

    /** What a Navidrome search asks for under [filter], [limit] of each kind the filter shows. */
    fun navidromeCounts(filter: SearchFilter, limit: Int): NavidromeSearchCounts = when (filter) {
        SearchFilter.ALL -> NavidromeSearchCounts(limit, limit, limit)
        SearchFilter.SONGS -> NavidromeSearchCounts(limit, 0, 0)
        SearchFilter.ALBUMS -> NavidromeSearchCounts(0, limit, 0)
        SearchFilter.ARTISTS -> NavidromeSearchCounts(0, 0, limit)
        SearchFilter.VIDEOS, SearchFilter.PLAYLISTS -> NavidromeSearchCounts(0, 0, 0)
    }

    /**
     * Rows from the extra sources first, then the online rows. A song that is already in the online
     * rows is not shown twice.
     */
    fun mergeRows(extra: List<SearchResult>, online: List<SearchResult>): List<SearchResult> {
        if (extra.isEmpty()) return online
        val onlineIds = HashSet<String>()
        online.forEach { row -> songOf(row)?.let { onlineIds.add(it.videoId) } }
        val unique = extra.filter { row ->
            val song = songOf(row)
            song == null || !onlineIds.contains(song.videoId)
        }
        return unique + online
    }

    private fun songOf(row: SearchResult): Song? = when (row) {
        is SearchResult.Track -> row.song
        is SearchResult.TopTrack -> row.song
        is SearchResult.Browse -> null
    }

    private fun fold(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .lowercase(Locale.ROOT)
            .replace(Regex("\\s+"), " ")
            .trim()

    /**
     * The songs that match every word of [query] in their title, artist or album (accents and case
     * ignored), best first: an exact title, then a title that starts with the query, then a title that
     * has every word, then the rest. Songs that rank the same keep the order they came in.
     */
    fun rankSongs(songs: List<Song>, query: String): List<Song> {
        val whole = fold(query)
        val words = whole.split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        return songs.mapNotNull { song ->
            val title = fold(song.title)
            val artist = fold(song.artist)
            val album = fold(song.albumName.orEmpty())
            val all = "$title $artist $album"
            if (!words.all { all.contains(it) }) return@mapNotNull null
            val rank = when {
                title == whole -> 0
                title.startsWith(whole) -> 1
                words.all { title.contains(it) } -> 2
                words.all { artist.contains(it) } -> 3
                else -> 4
            }
            rank to song
        }.sortedBy { it.first }.map { it.second }
    }

    /** An album tile's second line without the type word YouTube puts first ("Album", "EP", "Single"). */
    fun albumTileSubtitle(subtitle: String): String {
        val parts = subtitle.split('•', '·')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        val typeWords = setOf("album", "ep", "single")
        val kept = if (parts.isNotEmpty() && parts.first().lowercase(Locale.ROOT) in typeWords) parts.drop(1) else parts
        return kept.joinToString(" · ")
    }
}

/** Looks up the sources this app can already read, and searches the ones with no search of their own. */
internal object MusicSearchSources {
    /** The sources the menu offers, in menu order. Only sources that are set up are listed. */
    fun available(context: Context): List<MusicSearchSource> = buildList {
        add(MusicSearchSource.EVERYWHERE)
        add(MusicSearchSource.ONLINE)
        val playlistsHaveSongs = MusicLibrary.playlists.value.any { it.songs.isNotEmpty() }
        if (MusicLibrary.liked.value.isNotEmpty() || playlistsHaveSongs) add(MusicSearchSource.LIBRARY)
        if (LocalMusicRepository.hasPermission(context) ||
            LocalMusicRepository.tracks.value.isNotEmpty() ||
            MusicDownloads.state.value.completed.isNotEmpty()
        ) {
            add(MusicSearchSource.THIS_PHONE)
        }
        if (MusicNavidrome.config.value.configured) add(MusicSearchSource.NAVIDROME)
        if (MusicWebDav.config.value.configured) add(MusicSearchSource.WEBDAV)
        if (MusicAddonRegistry.configs.value.any { it.enabled }) add(MusicSearchSource.ADDONS)
    }

    /**
     * Rows from one extra source: songs, and for Navidrome also albums and artists as [filter] asks.
     * Throws when the source cannot be reached; the caller treats that as no rows.
     */
    suspend fun search(
        context: Context,
        source: MusicSearchSource,
        query: String,
        limit: Int,
        filter: SearchFilter = SearchFilter.ALL,
    ): List<SearchResult> = when (source) {
        MusicSearchSource.LIBRARY -> searchLibrary(query, limit)
        MusicSearchSource.THIS_PHONE -> searchPhone(context, query, limit)
        MusicSearchSource.NAVIDROME -> searchNavidrome(query, limit, filter)
        MusicSearchSource.WEBDAV -> MusicWebDavIndex.search(context, query, limit)
            .map { SearchResult.Track(MusicWebDavIndexLogic.songOf(it)) }
        MusicSearchSource.ADDONS -> MusicAddonRegistry.search(query)
            .map { SearchResult.Track(it.track.toSong(it.config)) }
        MusicSearchSource.EVERYWHERE, MusicSearchSource.ONLINE -> emptyList()
    }

    private fun searchLibrary(query: String, limit: Int): List<SearchResult> {
        val songs = (MusicLibrary.liked.value + MusicLibrary.playlists.value.flatMap { it.songs })
            .map { it.toSong() }
            .distinctBy { it.videoId }
        return MusicSearchScope.rankSongs(songs, query).take(limit).map { SearchResult.Track(it) }
    }

    private suspend fun searchPhone(context: Context, query: String, limit: Int): List<SearchResult> {
        // The files are only scanned once the Local tab asks, so a first search here starts the scan.
        if (LocalMusicRepository.tracks.value.isEmpty() && LocalMusicRepository.hasPermission(context)) {
            LocalMusicRepository.scan(context)
            delay(400L)
            withTimeoutOrNull(30_000L) { LocalMusicRepository.scanning.first { !it } }
        }
        val downloaded = MusicDownloads.state.value.completed.map { it.song }
        val songs = (LocalMusicRepository.tracks.value + downloaded).distinctBy { it.videoId }
        return MusicSearchScope.rankSongs(songs, query).take(limit).map { SearchResult.Track(it) }
    }

    /**
     * Navidrome's own search (the Subsonic search3 call), signed the way the rest of the client is.
     * Songs play; albums and artists open the normal detail page through their "navidrome:" browse ids.
     */
    private fun searchNavidrome(query: String, limit: Int, filter: SearchFilter): List<SearchResult> {
        if (!MusicNavidrome.config.value.configured) return emptyList()
        val counts = MusicSearchScope.navidromeCounts(filter, limit)
        if (counts.songs + counts.albums + counts.artists == 0) return emptyList()
        val found = MusicNavidrome.search(query, counts.songs, counts.albums, counts.artists).getOrThrow()
        return buildList<SearchResult> {
            found.songs.forEach { add(SearchResult.Track(it)) }
            found.albums.forEach { add(SearchResult.Browse(it)) }
            found.artists.forEach { add(SearchResult.Browse(it)) }
        }
    }
}
