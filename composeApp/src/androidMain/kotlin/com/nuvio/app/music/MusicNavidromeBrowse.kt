package com.nuvio.app.music

import com.nuvio.app.music.engine.data.model.BrowseItem
import com.nuvio.app.music.engine.data.model.BrowseType
import com.nuvio.app.music.engine.data.model.Song
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** One artist on a Navidrome server. */
data class NavidromeArtist(
    val id: String,
    val name: String,
    val coverArt: String?,
    val albumCount: Int,
)

/** An artist page: their albums, plus the server's top songs for them when it has any. */
data class NavidromeArtistDetail(
    val artist: NavidromeArtist,
    val albums: List<NavidromeAlbum>,
    val topSongs: List<Song>,
)

/** What one Subsonic search3 call found. Albums and artists come as rows the search page can open. */
internal data class NavidromeSearchResult(
    val songs: List<Song>,
    val albums: List<BrowseItem>,
    val artists: List<BrowseItem>,
)

/**
 * The browse ids Navidrome pages use, so a tap on an album or artist from search, Recent or an
 * artist's album shelf can open the app's normal detail page. Song ids ("navidrome:<id>") never
 * contain these prefixes, so the two kinds cannot be mixed up.
 */
internal object MusicNavidromeIds {
    const val AlbumPrefix = "navidrome:album:"
    const val ArtistPrefix = "navidrome:artist:"

    fun albumBrowseId(id: String): String = AlbumPrefix + id

    fun artistBrowseId(id: String): String = ArtistPrefix + id

    /** The Subsonic album id behind [browseId], or null when it is not a Navidrome album id. */
    fun albumIdOf(browseId: String): String? =
        browseId.takeIf { it.startsWith(AlbumPrefix) }?.removePrefix(AlbumPrefix)?.takeIf { it.isNotBlank() }

    /** The Subsonic artist id behind [browseId], or null when it is not a Navidrome artist id. */
    fun artistIdOf(browseId: String): String? =
        browseId.takeIf { it.startsWith(ArtistPrefix) }?.removePrefix(ArtistPrefix)?.takeIf { it.isNotBlank() }

    /** Whether [browseId] is a Navidrome album or artist page. */
    fun isNavidromeBrowseId(browseId: String): Boolean =
        browseId.startsWith(AlbumPrefix) || browseId.startsWith(ArtistPrefix)

    /** The page type a Navidrome browse id opens, whatever type the caller guessed. */
    fun typeOf(browseId: String): BrowseType? = when {
        browseId.startsWith(AlbumPrefix) -> BrowseType.ALBUM
        browseId.startsWith(ArtistPrefix) -> BrowseType.ARTIST
        else -> null
    }
}

/** Turns Subsonic JSON into the app's own models. Kept apart from the network code so it can be tested. */
internal object MusicNavidromeParser {
    /** A track from a song / entry object. Null when it has no id. */
    fun song(item: JSONObject, config: NavidromeConfig): Song? {
        val id = item.optString("id").takeIf { it.isNotBlank() } ?: return null
        val cover = item.optString("coverArt").takeIf { it.isNotBlank() }
        val albumId = item.optString("albumId").takeIf { it.isNotBlank() }
        val artistId = item.optString("artistId").takeIf { it.isNotBlank() }
        return Song(
            videoId = "navidrome:$id",
            title = item.optString("title").ifBlank { "Unknown track" },
            artist = item.optString("artist").ifBlank { "Navidrome" },
            thumbnailUrl = MusicNavidrome.coverUrl(config, cover),
            durationText = formatDuration(item.optInt("duration", 0)),
            // Prefixed so "Go to album" and "Go to artist" open the Navidrome pages, not a YouTube lookup.
            artistId = artistId?.let(MusicNavidromeIds::artistBrowseId),
            albumId = albumId?.let(MusicNavidromeIds::albumBrowseId),
            albumName = item.optString("album").takeIf { it.isNotBlank() },
            localUri = MusicNavidrome.apiUrl(config, "stream", mapOf("id" to id, "format" to "raw")),
        )
    }

    fun songs(array: JSONArray?, config: NavidromeConfig): List<Song> = buildList {
        for (i in 0 until (array?.length() ?: 0)) {
            array?.optJSONObject(i)?.let { song(it, config) }?.let(::add)
        }
    }

    /** An album from a list entry (getAlbumList2, getArtist or search3). Null when it has no id. */
    fun album(item: JSONObject): NavidromeAlbum? {
        val id = item.optString("id").takeIf { it.isNotBlank() } ?: return null
        return NavidromeAlbum(
            id = id,
            name = item.optString("name").ifBlank { item.optString("title") }.ifBlank { item.optString("album") },
            artist = item.optString("artist"),
            coverArt = item.optString("coverArt").takeIf { it.isNotBlank() },
            songCount = item.optInt("songCount", 0),
            year = item.optInt("year", 0),
        )
    }

    fun albums(array: JSONArray?): List<NavidromeAlbum> = buildList {
        for (i in 0 until (array?.length() ?: 0)) {
            array?.optJSONObject(i)?.let(::album)?.let(::add)
        }
    }

    fun artist(item: JSONObject): NavidromeArtist? {
        val id = item.optString("id").takeIf { it.isNotBlank() } ?: return null
        return NavidromeArtist(
            id = id,
            name = item.optString("name").ifBlank { item.optString("artist") }.ifBlank { "Unknown artist" },
            coverArt = item.optString("coverArt").takeIf { it.isNotBlank() },
            albumCount = item.optInt("albumCount", 0),
        )
    }

    /** "Artist · 2019", or just the artist when the year is unknown. */
    fun albumSubtitle(artist: String, year: Int): String =
        listOf(artist.trim(), year.takeIf { it > 0 }?.toString().orEmpty())
            .filter { it.isNotEmpty() }
            .joinToString(" · ")

    /** "1 album" / "12 albums"; blank when the server did not say. */
    fun artistSubtitle(albumCount: Int): String = when {
        albumCount <= 0 -> ""
        albumCount == 1 -> "1 album"
        else -> "$albumCount albums"
    }

    fun albumRow(album: NavidromeAlbum, config: NavidromeConfig): BrowseItem = BrowseItem(
        browseId = MusicNavidromeIds.albumBrowseId(album.id),
        title = album.name.ifBlank { "Unknown album" },
        subtitle = albumSubtitle(album.artist, album.year),
        thumbnailUrl = MusicNavidrome.coverUrl(config, album.coverArt),
        type = BrowseType.ALBUM,
    )

    fun artistRow(artist: NavidromeArtist, config: NavidromeConfig): BrowseItem = BrowseItem(
        browseId = MusicNavidromeIds.artistBrowseId(artist.id),
        title = artist.name,
        subtitle = artistSubtitle(artist.albumCount),
        thumbnailUrl = MusicNavidrome.coverUrl(config, artist.coverArt),
        type = BrowseType.ARTIST,
    )

    /** The `subsonic-response` object of a search3 call, read into songs, album rows and artist rows. */
    fun searchResult(root: JSONObject, config: NavidromeConfig): NavidromeSearchResult {
        val result = root.optJSONObject("searchResult3")
        val albums = albums(result?.optJSONArray("album")).map { albumRow(it, config) }
        val artists = buildList {
            val array = result?.optJSONArray("artist")
            for (i in 0 until (array?.length() ?: 0)) {
                array?.optJSONObject(i)?.let(::artist)?.let { add(artistRow(it, config)) }
            }
        }
        return NavidromeSearchResult(
            songs = songs(result?.optJSONArray("song"), config),
            albums = albums,
            artists = artists,
        )
    }

    /** The songs of a getTopSongs response; empty when the server has none (it needs a Last.fm key). */
    fun topSongs(root: JSONObject, config: NavidromeConfig): List<Song> =
        songs(root.optJSONObject("topSongs")?.optJSONArray("song"), config)

    /** The artist and albums of a getArtist response. Null when the response has no artist object. */
    fun artistWithAlbums(root: JSONObject): Pair<NavidromeArtist, List<NavidromeAlbum>>? {
        val item = root.optJSONObject("artist") ?: return null
        val albums = albums(item.optJSONArray("album"))
        val artist = artist(item)?.let { if (it.albumCount <= 0) it.copy(albumCount = albums.size) else it }
            ?: return null
        return artist to albums
    }

    fun formatDuration(seconds: Int): String {
        if (seconds <= 0) return ""
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        return if (h > 0) {
            String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        } else {
            String.format(Locale.US, "%d:%02d", m, s)
        }
    }
}
