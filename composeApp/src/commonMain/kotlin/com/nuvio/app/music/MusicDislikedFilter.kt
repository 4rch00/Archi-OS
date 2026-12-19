package com.nuvio.app.music

import com.nuvio.app.music.engine.data.model.HomeShelf
import com.nuvio.app.music.engine.data.model.SearchResult
import com.nuvio.app.music.engine.data.model.ShelfItem
import com.nuvio.app.music.engine.data.model.Song

/** True when the listener has thumbs-downed this song under any of its versions. */
internal fun Song.isDisliked(keys: Set<String>): Boolean =
    keys.isNotEmpty() && MusicSettings.songKey(this) in keys

/** As [isDisliked], against the currently stored dislike list. */
internal fun Song.isDisliked(): Boolean = isDisliked(MusicSettings.disliked.value)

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
        musicVideos = musicVideos.withoutDislikedSongs(keys),
        onRepeat = onRepeat.withoutDislikedSongs(keys),
        forgotten = forgotten.withoutDislikedSongs(keys),
        because = because.mapNotNull { it.withoutDisliked(keys) },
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
        addonRows = addonRows.mapNotNull { it.withoutDisliked(keys) }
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
    return copy(selectedShelves = selectedShelves.withoutDislikedShelves(keys))
}

internal fun MusicHomeState.withoutDisliked(keys: Set<String>): MusicHomeState {
    if (keys.isEmpty()) return this
    return copy(
        shelves = shelves.withoutDislikedShelves(keys),
        curation = curation.withoutDisliked(keys)
    )
}

internal fun MusicAccountLibraryState.withoutDisliked(keys: Set<String>): MusicAccountLibraryState {
    if (keys.isEmpty()) return this
    return copy(liked = liked.withoutDislikedSongs(keys))
}

internal fun MusicUiState.withoutDisliked(keys: Set<String>): MusicUiState {
    if (keys.isEmpty()) return this
    return copy(
        home = home.withoutDisliked(keys),
        search = search.withoutDisliked(keys),
        detail = detail.withoutDisliked(keys),
        explore = explore.withoutDisliked(keys),
        accountLibrary = accountLibrary.withoutDisliked(keys)
    )
}

internal fun GeminiAlbum.withoutDisliked(keys: Set<String>): GeminiAlbum? {
    if (keys.isEmpty()) return this
    val kept = tracks.withoutDislikedSongs(keys)
    return if (kept.isEmpty()) null else copy(tracks = kept)
}

internal fun MusicGeminiUiState.withoutDisliked(keys: Set<String>): MusicGeminiUiState {
    if (keys.isEmpty()) return this
    return copy(
        tracks = tracks.withoutDislikedSongs(keys),
        albums = albums.mapNotNull { it.withoutDisliked(keys) }
    )
}

internal fun StoredSong.isDisliked(keys: Set<String>): Boolean =
    keys.isNotEmpty() && MusicSettings.songKey(title, artist) in keys

internal fun StoredPlaylist.withoutDisliked(keys: Set<String>): StoredPlaylist {
    if (keys.isEmpty()) return this
    return copy(songs = songs.filterNot { it.isDisliked(keys) })
}

internal fun MusicDownloadItem.isDisliked(keys: Set<String>): Boolean =
    song.isDisliked(keys)

internal fun List<MusicDownloadItem>.withoutDisliked(keys: Set<String>): List<MusicDownloadItem> =
    if (keys.isEmpty()) this else filterNot { it.isDisliked(keys) }

internal fun MusicDownloadsState.withoutDisliked(keys: Set<String>): MusicDownloadsState {
    if (keys.isEmpty()) return this
    return copy(
        items = items.withoutDisliked(keys),
        starting = starting.filterValues { !it.isDisliked(keys) }
    )
}

internal fun NavidromeAlbumDetail.withoutDisliked(keys: Set<String>): NavidromeAlbumDetail {
    if (keys.isEmpty()) return this
    return copy(songs = songs.withoutDislikedSongs(keys))
}

internal fun NavidromePlaylistDetail.withoutDisliked(keys: Set<String>): NavidromePlaylistDetail {
    if (keys.isEmpty()) return this
    return copy(songs = songs.withoutDislikedSongs(keys))
}
