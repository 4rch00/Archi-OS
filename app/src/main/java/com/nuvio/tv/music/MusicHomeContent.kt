package com.nuvio.tv.music

import com.music.bitchord.data.model.Song

/** Rows a list needs before it is worth showing on Home. */
internal const val MusicHomeMinListRows = 3

/** The most songs a Home list keeps. */
internal const val MusicHomeMaxListSongs = 18

private val YoutubeIdPattern = Regex("[A-Za-z0-9_-]{11}")

/** The cover to show for a song nothing else has a cover for. Null for a song that is not YouTube's. */
internal fun fallbackHomeCover(videoId: String): String? =
    videoId.takeIf { YoutubeIdPattern.matches(it) }?.let { "https://i.ytimg.com/vi/$it/hqdefault.jpg" }

/** Songs by video id, the first one seen winning. Used to give listened tracks their own cover. */
internal fun knownHomeSongs(vararg lists: List<Song>): Map<String, Song> {
    val known = LinkedHashMap<String, Song>()
    lists.forEach { list ->
        list.forEach { song -> if (song.videoId.isNotBlank()) known.putIfAbsent(song.videoId, song) }
    }
    return known
}

internal fun MusicTrackListen.toHomeSong(known: Map<String, Song>): Song = known[videoId] ?: Song(
    videoId = videoId,
    title = title,
    artist = artist,
    thumbnailUrl = fallbackHomeCover(videoId),
    artistId = artistId,
    isVideo = isVideo
)

private fun List<MusicTrackListen>.toHomeList(known: Map<String, Song>, limit: Int): List<Song> =
    filter { it.videoId.isNotBlank() && it.title.isNotBlank() }
        .distinctBy { it.videoId }
        .take(limit)
        .map { it.toHomeSong(known) }
        .takeIf { it.size >= MusicHomeMinListRows }
        .orEmpty()

/** The songs played most, ties by what was heard last. A song heard once does not count. */
internal fun mostPlayedSongs(
    listens: List<MusicTrackListen>,
    known: Map<String, Song>,
    limit: Int = MusicHomeMaxListSongs
): List<Song> = listens
    .filter { it.plays >= 2 }
    .sortedWith(compareByDescending<MusicTrackListen> { it.plays }.thenByDescending { it.lastPlayedMs })
    .toHomeList(known, limit)

/** What was played lately, newest first. */
internal fun historySongs(
    listens: List<MusicTrackListen>,
    known: Map<String, Song>,
    limit: Int = MusicHomeMaxListSongs
): List<Song> = listens
    .filter { it.lastPlayedMs > 0L }
    .sortedByDescending { it.lastPlayedMs }
    .toHomeList(known, limit)

private val LiveShowPattern = Regex(
    """\b(live|concert|tiny desk|unplugged|live session|performs|performance)\b""",
    RegexOption.IGNORE_CASE
)

/** The music videos whose title says they are a live performance; fewer than three gives nothing. */
internal fun liveShowSongs(videos: List<Song>, limit: Int = 12): List<Song> = videos
    .filter { it.isVideo && it.videoId.isNotBlank() && LiveShowPattern.containsMatchIn(it.title) }
    .distinctBy { it.videoId }
    .take(limit)
    .takeIf { it.size >= MusicHomeMinListRows }
    .orEmpty()

/** New releases from the artists the listener plays, as the curation ranked them. */
internal fun newReleases(releases: List<MusicRelease>, limit: Int = 15): List<MusicRelease> =
    releases.filter { it.title.isNotBlank() && it.browseId.isNotBlank() }
        .distinctBy { it.browseId }
        .take(limit)
