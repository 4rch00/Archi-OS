package com.nuvio.tv.music

import com.music.bitchord.data.model.HomeShelf
import com.music.bitchord.data.model.SearchResult
import com.music.bitchord.data.model.ShelfItem
import com.music.bitchord.data.model.Song

/** True when the listener has thumbs-downed this song under any of its versions. */
internal fun Song.isDisliked(keys: Set<String>): Boolean =
    keys.isNotEmpty() && MusicSettings.songKey(this) in keys

internal fun List<Song>.withoutDislikedSongs(keys: Set<String>): List<Song> =
    if (keys.isEmpty()) this else filterNot { it.isDisliked(keys) }

/** A plain track card rather than an album, playlist or artist card. */
internal fun ShelfItem.isSongCard(): Boolean = browseId == null && !videoId.isNullOrBlank()

internal fun ShelfItem.isDisliked(keys: Set<String>): Boolean =
    keys.isNotEmpty() && isSongCard() && MusicSettings.songKey(title, subtitle) in keys

internal fun ShelfItem.withoutDisliked(keys: Set<String>): ShelfItem? =
    if (isDisliked(keys)) null else this

internal fun List<ShelfItem>.withoutDislikedShelfItems(keys: Set<String>): List<ShelfItem> =
    if (keys.isEmpty()) this else filterNot { it.isDisliked(keys) }

internal fun HomeShelf.withoutDisliked(keys: Set<String>): HomeShelf? {
    if (keys.isEmpty()) return this
    val kept = items.mapNotNull { it.withoutDisliked(keys) }
    return if (kept.isEmpty()) null else copy(items = kept)
}

internal fun List<HomeShelf>.withoutDislikedShelves(keys: Set<String>): List<HomeShelf> =
    if (keys.isEmpty()) this else mapNotNull { it.withoutDisliked(keys) }

internal fun MusicCuratedMix.withoutDisliked(keys: Set<String>): MusicCuratedMix? {
    if (keys.isEmpty()) return this
    val kept = tracks.withoutDislikedSongs(keys)
    return if (kept.isEmpty()) null else copy(tracks = kept)
}

internal fun MusicCuratedFeed.withoutDisliked(keys: Set<String>): MusicCuratedFeed? {
    if (keys.isEmpty()) return this
    val kept = tracks.withoutDislikedSongs(keys)
    return if (kept.isEmpty()) null else copy(tracks = kept)
}

internal fun MusicCuration.withoutDisliked(keys: Set<String>): MusicCuration {
    if (keys.isEmpty()) return this
    return copy(
        quickPicks = quickPicks.withoutDislikedSongs(keys),
        dailyMixes = dailyMixes.mapNotNull { it.withoutDisliked(keys) },
        onRepeat = onRepeat.withoutDislikedSongs(keys),
        forgotten = forgotten.withoutDislikedSongs(keys),
        because = because.mapNotNull { it.withoutDisliked(keys) },
        musicVideos = musicVideos.withoutDislikedSongs(keys),
        moreLike = moreLike.mapNotNull { row ->
            row.songs.withoutDislikedSongs(keys).takeIf { it.isNotEmpty() }?.let { row.copy(songs = it) }
        },
        genreRows = genreRows.mapNotNull { row ->
            row.tracks.withoutDislikedSongs(keys).takeIf { it.isNotEmpty() }?.let { row.copy(tracks = it) }
        },
        discoverWeekly = discoverWeekly?.withoutDisliked(keys)
    )
}

internal fun SearchResult.withoutDisliked(keys: Set<String>): SearchResult? =
    when (this) {
        is SearchResult.TopTrack -> if (song.isDisliked(keys)) null else this
        is SearchResult.Track -> if (song.isDisliked(keys)) null else this
        is SearchResult.Browse -> this
    }

internal fun MusicSearchState.withoutDisliked(keys: Set<String>): MusicSearchState {
    if (keys.isEmpty()) return this
    return copy(
        rows = rows.mapNotNull { it.withoutDisliked(keys) },
        addonRows = addonRows.mapNotNull { it.withoutDisliked(keys) },
        typeahead = typeahead.mapNotNull { it.withoutDisliked(keys) }
    )
}

internal fun MusicDetailState.withoutDisliked(keys: Set<String>): MusicDetailState {
    if (keys.isEmpty()) return this
    return copy(
        songs = songs.withoutDislikedSongs(keys),
        suggested = suggested.withoutDislikedSongs(keys),
        sections = sections.withoutDislikedShelves(keys)
    )
}

internal fun MusicExploreState.withoutDisliked(keys: Set<String>): MusicExploreState {
    if (keys.isEmpty()) return this
    return copy(
        releases = releases.withoutDislikedShelves(keys),
        charts = charts.withoutDislikedShelves(keys),
        selectedShelves = selectedShelves.withoutDislikedShelves(keys)
    )
}

internal fun MusicAccountLibraryState.withoutDisliked(keys: Set<String>): MusicAccountLibraryState {
    if (keys.isEmpty()) return this
    return copy(liked = liked.withoutDislikedSongs(keys))
}

internal fun MusicUiState.withoutDisliked(keys: Set<String>): MusicUiState {
    if (keys.isEmpty()) return this
    return copy(
        home = home.copy(
            shelves = home.shelves.withoutDislikedShelves(keys),
            curation = home.curation.withoutDisliked(keys)
        ),
        search = search.withoutDisliked(keys),
        detail = detail.withoutDisliked(keys),
        explore = explore.withoutDisliked(keys),
        accountLibrary = accountLibrary.withoutDisliked(keys)
    )
}

internal fun MusicGeminiUiState.withoutDisliked(keys: Set<String>): MusicGeminiUiState {
    if (keys.isEmpty()) return this
    return copy(
        tracks = tracks.withoutDislikedSongs(keys),
        albums = albums.mapNotNull { it.withoutDisliked(keys) }
    )
}

internal fun StoredPlaylist.withoutDisliked(keys: Set<String>): StoredPlaylist {
    if (keys.isEmpty()) return this
    return copy(songs = songs.filterNot { MusicSettings.songKey(it.title, it.artist) in keys })
}
