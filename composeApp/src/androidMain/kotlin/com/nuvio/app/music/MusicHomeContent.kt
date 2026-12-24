package com.nuvio.app.music

import com.nuvio.app.music.engine.data.innertube.InnertubeParser
import com.nuvio.app.music.engine.data.model.HomeShelf
import com.nuvio.app.music.engine.data.model.ShelfItem
import com.nuvio.app.music.engine.data.model.Song

/*
 * The data side of the new Music Home: which slides the banner has, what each section lists and which
 * sections have anything to show. Nothing here draws or touches Android, so it is all unit tested.
 */

/** Rows a ranked or paged list needs before it is worth showing. */
internal const val MusicHomeMinListRows = 3

/** The rows on each page of the paged and ranked lists. */
internal const val MusicHomePageRows = 3

/** The most songs a paged or ranked list keeps (six pages of three). */
internal const val MusicHomeMaxListSongs = 18

/** How long a banner slide stays before the next one fades in. */
internal const val MusicHomeHeroIntervalMs = 6_000L

// ---------------------------------------------------------------------------------------------
// The banner
// ---------------------------------------------------------------------------------------------

/**
 * One slide of the banner. [queue] is what its Play button plays (empty when the slide can only be
 * opened); [open] is the page its second button opens, when it has one. [mixNumber] and
 * [discoverWeekly] let the screen name a mix in the phone's language.
 */
internal data class MusicHomeHeroSlide(
    val kind: MusicHomeHeroKind,
    val key: String,
    val title: String,
    val subtitle: String,
    val coverUrl: String?,
    val queue: List<Song> = emptyList(),
    val open: ShelfItem? = null,
    val mixNumber: Int? = null,
    val discoverWeekly: Boolean = false,
    /** For a "because" slide: the artist or the song it grew out of, and its picture. */
    val reason: String = "",
    val reasonCoverUrl: String? = null,
    val reasonIsArtist: Boolean = false,
)

/**
 * The slides, in the order they rotate: On repeat, Jump back in, New release, Your mix, with the "because you listen
 * to" picks dealt out between them, one first. A kind in
 * [kindsOff] is left out, and so is any kind with nothing behind it. Two song slides never lead
 * with the same song.
 */
internal fun buildMusicHomeHeroSlides(
    recent: List<Song>,
    curation: MusicCuration,
    kindsOff: Set<MusicHomeHeroKind> = emptySet(),
): List<MusicHomeHeroSlide> {
    val slides = ArrayList<MusicHomeHeroSlide>()
    val leads = HashSet<String>()

    fun addSongSlide(kind: MusicHomeHeroKind, songs: List<Song>) {
        if (kind in kindsOff) return
        val start = songs.indexOfFirst { it.videoId.isNotBlank() && it.title.isNotBlank() }
        if (start < 0) return
        val lead = songs[start]
        if (!leads.add(lead.videoId)) return
        slides += MusicHomeHeroSlide(
            kind = kind,
            key = "${kind.id}:${lead.videoId}",
            title = lead.title,
            subtitle = lead.artist,
            coverUrl = lead.thumbnailUrl,
            queue = songs.drop(start),
        )
    }

    addSongSlide(MusicHomeHeroKind.ON_REPEAT, curation.onRepeat)
    addSongSlide(MusicHomeHeroKind.JUMP_BACK_IN, recent)

    if (MusicHomeHeroKind.NEW_FROM_ARTIST !in kindsOff) {
        val release = curation.releaseRadar.firstOrNull { it.title.isNotBlank() && it.browseId.isNotBlank() }
        if (release != null) {
            val playable = release.videoId?.takeIf { it.isNotBlank() }?.let { id ->
                Song(
                    videoId = id,
                    title = release.title,
                    artist = release.artist,
                    thumbnailUrl = release.thumbnailUrl,
                )
            }
            slides += MusicHomeHeroSlide(
                kind = MusicHomeHeroKind.NEW_FROM_ARTIST,
                key = "${MusicHomeHeroKind.NEW_FROM_ARTIST.id}:${release.browseId}",
                title = release.title,
                subtitle = release.artist,
                coverUrl = release.thumbnailUrl,
                queue = listOfNotNull(playable),
                open = ShelfItem(
                    title = release.title,
                    subtitle = release.artist,
                    thumbnailUrl = release.thumbnailUrl,
                    videoId = null,
                    browseId = release.browseId,
                ),
            )
        }
    }

    if (MusicHomeHeroKind.YOUR_MIX !in kindsOff) {
        val dailyIndex = curation.dailyMixes.indexOfFirst { it.tracks.isNotEmpty() }
        val mix = if (dailyIndex >= 0) {
            curation.dailyMixes[dailyIndex]
        } else {
            curation.discoverWeekly?.takeIf { it.tracks.isNotEmpty() }
        }
        if (mix != null) {
            slides += MusicHomeHeroSlide(
                kind = MusicHomeHeroKind.YOUR_MIX,
                key = "${MusicHomeHeroKind.YOUR_MIX.id}:${mix.id}",
                title = mix.name,
                subtitle = mix.artists.take(3).joinToString(", "),
                coverUrl = mix.tracks.firstOrNull { !it.thumbnailUrl.isNullOrBlank() }?.thumbnailUrl,
                queue = mix.tracks,
                mixNumber = if (dailyIndex >= 0) dailyIndex + 1 else null,
                discoverWeekly = dailyIndex < 0,
            )
        }
    }
    if (MusicHomeHeroKind.BECAUSE in kindsOff) return slides

    fun because(reason: String, cover: String?, isArtist: Boolean, songs: List<Song>): MusicHomeHeroSlide? {
        val lead = songs.firstOrNull { it.title.isNotBlank() && !it.thumbnailUrl.isNullOrBlank() && it.videoId !in leads }
        if (reason.isBlank() || lead == null) return null
        leads += lead.videoId
        return MusicHomeHeroSlide(
            kind = MusicHomeHeroKind.BECAUSE,
            key = "${MusicHomeHeroKind.BECAUSE.id}:${lead.videoId}",
            title = lead.title,
            subtitle = lead.artist,
            coverUrl = lead.thumbnailUrl,
            queue = listOf(lead) + songs.filterNot { it.videoId == lead.videoId },
            reason = reason,
            reasonCoverUrl = cover,
            reasonIsArtist = isArtist,
        )
    }
    val picks = curation.moreLike.take(MusicHomeHeroArtistPicks).mapNotNull { because(it.artist, it.avatarUrl, true, it.songs) } +
        curation.because.take(MusicHomeHeroSongPicks).mapNotNull { because(it.title, it.coverUrl, false, it.tracks) }
    return buildList {
        for (i in 0 until maxOf(picks.size, slides.size)) {
            picks.getOrNull(i)?.let(::add)
            slides.getOrNull(i)?.let(::add)
        }
    }
}

private const val MusicHomeHeroArtistPicks = 3
private const val MusicHomeHeroSongPicks = 1

/** Where the slide at [current] goes next: the one after it, and round to the first after the last. */
internal fun nextHeroIndex(current: Int, count: Int): Int =
    if (count <= 1) 0 else (clampHeroIndex(current, count) + 1) % count

internal fun clampHeroIndex(index: Int, count: Int): Int =
    if (count <= 0) 0 else index.coerceIn(0, count - 1)

/**
 * Whether the banner turns by itself. It needs more than one slide and animation on, and it stands still
 * while [paused].
 */
internal fun heroAutoAdvances(count: Int, motionScale: Float, paused: Boolean): Boolean =
    count > 1 && motionScale > 0f && !paused

/**
 * The banner pauses while a finger is on it, while the app is not in the foreground (screen off, another
 * app), while it has scrolled out of view and while the page is scrolling.
 */
internal fun heroPaused(touching: Boolean, resumed: Boolean, onScreen: Boolean, listScrolling: Boolean): Boolean =
    touching || !resumed || !onScreen || listScrolling

// ---------------------------------------------------------------------------------------------
// Paged and ranked lists
// ---------------------------------------------------------------------------------------------

/** One page of the paged lists. [firstRank] is the number the page's first row carries in a ranking. */
internal data class MusicHomePage<T>(val items: List<T>, val firstRank: Int) {
    fun rankOf(indexInPage: Int): Int = firstRank + indexInPage
}

/** Splits [items] into pages of [pageSize] rows (the last page may be shorter), numbering from 1. */
internal fun <T> musicHomePages(
    items: List<T>,
    pageSize: Int = MusicHomePageRows,
    maxItems: Int = MusicHomeMaxListSongs,
): List<MusicHomePage<T>> {
    if (pageSize <= 0) return emptyList()
    return items.take(maxItems).chunked(pageSize).mapIndexed { index, chunk ->
        MusicHomePage(chunk, index * pageSize + 1)
    }
}

// ---------------------------------------------------------------------------------------------
// Songs from what was listened to
// ---------------------------------------------------------------------------------------------

private val YoutubeIdPattern = Regex("^[A-Za-z0-9_-]{11}$")

/** A cover for a song the library holds no picture of: the video thumbnail, but only for real YouTube ids. */
internal fun fallbackHomeCover(videoId: String): String? =
    videoId.takeIf { YoutubeIdPattern.matches(it) }?.let { "https://i.ytimg.com/vi/$it/hqdefault.jpg" }

/** Songs by video id, the first one seen winning. Used to give listened tracks their library cover. */
internal fun knownHomeSongs(vararg lists: List<Song>): Map<String, Song> {
    val known = LinkedHashMap<String, Song>()
    for (list in lists) {
        for (song in list) {
            if (song.videoId.isNotBlank() && song.videoId !in known) known[song.videoId] = song
        }
    }
    return known
}

internal fun MusicTrackListen.toHomeSong(known: Map<String, Song>): Song =
    known[videoId] ?: Song(
        videoId = videoId,
        title = title,
        artist = artist,
        thumbnailUrl = fallbackHomeCover(videoId),
        artistId = artistId,
        isVideo = isVideo,
    )

/**
 * The most played songs, most played first and ties by what was heard last. A song heard once does not
 * count, and fewer than [MusicHomeMinListRows] such songs gives nothing.
 */
internal fun mostPlayedSongs(
    listens: List<MusicTrackListen>,
    known: Map<String, Song>,
    limit: Int = MusicHomeMaxListSongs,
): List<Song> {
    val songs = listens
        .filter { it.videoId.isNotBlank() && it.title.isNotBlank() && it.plays >= 2 }
        .sortedWith(compareByDescending<MusicTrackListen> { it.plays }.thenByDescending { it.lastPlayedMs })
        .distinctBy { it.videoId }
        .take(limit)
        .map { it.toHomeSong(known) }
    return if (songs.size >= MusicHomeMinListRows) songs else emptyList()
}

/** What was played lately, newest first; fewer than [MusicHomeMinListRows] songs gives nothing. */
internal fun historySongs(
    listens: List<MusicTrackListen>,
    known: Map<String, Song>,
    limit: Int = MusicHomeMaxListSongs,
): List<Song> {
    val songs = listens
        .filter { it.videoId.isNotBlank() && it.title.isNotBlank() && it.lastPlayedMs > 0L }
        .sortedByDescending { it.lastPlayedMs }
        .distinctBy { it.videoId }
        .take(limit)
        .map { it.toHomeSong(known) }
    return if (songs.size >= MusicHomeMinListRows) songs else emptyList()
}

// ---------------------------------------------------------------------------------------------
// Sections built from the curation
// ---------------------------------------------------------------------------------------------

/** "More like <artist>": songs near the artist of a Daily Mix, without that artist's own songs. */
data class MusicHomeMoreLike(
    val artist: String,
    val avatarUrl: String?,
    val songs: List<Song>,
)

private fun creditedKeys(song: Song): Set<String> =
    MusicFilters.splitArtistNames(song.artist).map { MusicFilters.normalizeArtistName(it) }
        .filter { it.isNotBlank() }
        .toSet()

internal const val MusicHomeMoreLikeSections = 2
internal const val MusicHomeMoreLikeMinSongs = 4

/**
 * One section per Daily Mix whose anchor artist leaves at least [MusicHomeMoreLikeMinSongs] songs by
 * other artists, at most [maxSections]. A mix is built around the artist the listener plays most, so
 * the rest of it is what sits near that artist. No genre information exists, so nothing is guessed from one.
 */
internal fun moreLikeSections(
    mixes: List<MusicCuratedMix>,
    maxSections: Int = MusicHomeMoreLikeSections,
): List<MusicHomeMoreLike> {
    val seen = HashSet<String>()
    val sections = ArrayList<MusicHomeMoreLike>()
    for (mix in mixes) {
        if (sections.size >= maxSections) break
        val anchor = mix.artists.firstOrNull()?.takeIf { it.isNotBlank() } ?: continue
        val anchorKey = MusicFilters.normalizeArtistName(anchor)
        if (anchorKey.isBlank() || !seen.add(anchorKey)) continue
        val others = mix.tracks
            .filter { !it.isVideo && anchorKey !in creditedKeys(it) }
            .distinctBy { it.videoId }
            .take(15)
        if (others.size < MusicHomeMoreLikeMinSongs) continue
        val avatar = mix.tracks.firstOrNull { anchorKey in creditedKeys(it) && !it.thumbnailUrl.isNullOrBlank() }
            ?.thumbnailUrl
        sections += MusicHomeMoreLike(artist = anchor, avatarUrl = avatar, songs = others)
    }
    return sections
}

private val LiveShowPattern = Regex(
    """\b(live|concert|tiny desk|unplugged|live session|performs|performance)\b""",
    RegexOption.IGNORE_CASE
)

internal const val MusicHomeMinLiveShows = 3

/** The music videos whose title says they are a live performance; fewer than three gives nothing. */
internal fun liveShowSongs(videos: List<Song>, limit: Int = 12): List<Song> {
    val shows = videos
        .filter { it.isVideo && it.videoId.isNotBlank() && LiveShowPattern.containsMatchIn(it.title) }
        .distinctBy { it.videoId }
        .take(limit)
    return if (shows.size >= MusicHomeMinLiveShows) shows else emptyList()
}

/** New releases from the artists the listener plays, newest first, as the curation ranked them. */
internal fun newReleases(releases: List<MusicRelease>, limit: Int = 15): List<MusicRelease> =
    releases.filter { it.title.isNotBlank() && it.browseId.isNotBlank() }
        .distinctBy { it.browseId }
        .take(limit)

/** The artist-list card: artists close to the listener's own and songs from artists new to them. */
internal data class MusicHomeArtistList(
    val artists: List<MusicRelatedArtist>,
    val songs: List<Song>,
)

internal const val MusicHomeMinRelatedArtists = 3

internal fun artistListCard(
    fansAlsoLike: List<MusicRelatedArtist>,
    discoverWeekly: MusicCuratedMix?,
): MusicHomeArtistList? {
    val artists = fansAlsoLike.filter { it.name.isNotBlank() && it.browseId.isNotBlank() }
        .distinctBy { it.browseId }
        .take(12)
    if (artists.size < MusicHomeMinRelatedArtists) return null
    val songs = discoverWeekly?.tracks.orEmpty()
        .filter { it.videoId.isNotBlank() && !it.thumbnailUrl.isNullOrBlank() }
        .distinctBy { it.videoId }
        .take(12)
    return MusicHomeArtistList(artists, songs)
}

// ---------------------------------------------------------------------------------------------
// What Home has to show
// ---------------------------------------------------------------------------------------------

/** Everything the sections list, worked out once. A row with nothing in it is not drawn. */
internal data class MusicHomeContent(
    val heroSlides: List<MusicHomeHeroSlide> = emptyList(),
    val recents: List<Song> = emptyList(),
    /** True when the Liked tile can open the Liked page, which keeps Recently played on screen. */
    val likedTile: Boolean = false,
    val playlistCount: Int = 0,
    val geminiTrackCount: Int = 0,
    val geminiAlbumCount: Int = 0,
    val curation: MusicCuration = MusicCuration(),
    val mostPlayed: List<Song> = emptyList(),
    val history: List<Song> = emptyList(),
    val moreLike: List<MusicHomeMoreLike> = emptyList(),
    val liveShows: List<Song> = emptyList(),
    val newReleases: List<MusicRelease> = emptyList(),
    val artistList: MusicHomeArtistList? = null,
    val recommended: List<Song> = emptyList(),
) {
    fun hasContent(row: MusicHomeRow): Boolean = when (row) {
        MusicHomeRow.HERO -> heroSlides.isNotEmpty()
        MusicHomeRow.RECENTS -> recents.isNotEmpty() || likedTile
        MusicHomeRow.PLAYLISTS -> playlistCount > 0
        MusicHomeRow.GEMINI_TRACKS -> geminiTrackCount > 0
        MusicHomeRow.GEMINI_ALBUMS -> geminiAlbumCount > 0
        MusicHomeRow.QUICK_PICKS -> curation.quickPicks.isNotEmpty()
        MusicHomeRow.DAILY_MIXES -> curation.dailyMixes.isNotEmpty()
        MusicHomeRow.MUSIC_VIDEOS -> curation.musicVideos.isNotEmpty()
        MusicHomeRow.ON_REPEAT -> curation.onRepeat.isNotEmpty()
        MusicHomeRow.BECAUSE -> curation.because.isNotEmpty()
        MusicHomeRow.GENRES -> curation.genreRows.isNotEmpty()
        MusicHomeRow.FORGOTTEN -> curation.forgotten.isNotEmpty()
        MusicHomeRow.MOST_PLAYED -> mostPlayed.isNotEmpty()
        MusicHomeRow.HISTORY -> history.isNotEmpty()
        MusicHomeRow.MORE_LIKE -> moreLike.isNotEmpty()
        MusicHomeRow.LIVE_SHOWS -> liveShows.isNotEmpty()
        MusicHomeRow.NEW_FROM_ARTISTS -> newReleases.isNotEmpty()
        MusicHomeRow.ARTIST_LIST -> artistList != null
        MusicHomeRow.RECOMMENDED -> recommended.isNotEmpty()
    }
}

/**
 * Works out [MusicHomeContent]. [listens] are the tracks the listening store holds; [known] gives them the
 * covers the library already has.
 */
internal fun buildMusicHomeContent(
    recents: List<Song>,
    likedTile: Boolean,
    playlistCount: Int,
    geminiTrackCount: Int,
    geminiAlbumCount: Int,
    curation: MusicCuration,
    listens: List<MusicTrackListen>,
    known: Map<String, Song>,
    heroKindsOff: Set<MusicHomeHeroKind> = emptySet(),
    recommended: List<Song> = emptyList(),
): MusicHomeContent = MusicHomeContent(
    heroSlides = buildMusicHomeHeroSlides(recents, curation, heroKindsOff),
    recents = recents,
    likedTile = likedTile,
    playlistCount = playlistCount,
    geminiTrackCount = geminiTrackCount,
    geminiAlbumCount = geminiAlbumCount,
    curation = curation,
    mostPlayed = mostPlayedSongs(listens, known),
    history = historySongs(listens, known),
    moreLike = curation.moreLike.ifEmpty { moreLikeSections(curation.dailyMixes) },
    liveShows = liveShowSongs(curation.musicVideos),
    newReleases = newReleases(curation.releaseRadar),
    artistList = artistListCard(curation.fansAlsoLike, curation.discoverWeekly),
    recommended = recommended,
)

internal const val MusicHomeRecommendedCount = 18

private val CompilationTitle = Regex("""(?i)\b(playlist|compilation|full album)\b""")

/**
 * A "song" that is really a generated mix or a long compilation upload: its credit is a list of artists ending in
 * "and more", or its title says Playlist, Compilation or Full album. Such an item plays, but it is not a pick.
 */
internal fun Song.isMixOrCompilation(): Boolean {
    val credit = artist.withoutChannelHandles().trim().lowercase()
    return credit.endsWith("and more") || CompilationTitle.containsMatchIn(title)
}

/**
 * A feed card that opens a generated mix or radio ("Replay Mix", "Malachiii, Post Malone, and more") instead of
 * one song. It plays, so it carries a video id, but it is not a song pick: its title is the mix's name and its
 * credit is a list of artists.
 */
internal fun ShelfItem.isMixCard(): Boolean {
    val list = playlistId.orEmpty()
    if (list.startsWith("RD") && !list.startsWith("RDAMVM")) return true
    val credit = subtitle.trim().lowercase()
    return credit.endsWith("and more") || credit.startsWith("playlist")
}

private val RecommendedShelfWords = listOf("quick pick", "start radio", "recommended", "for you", "listen again")

/**
 * "Recommended for you", the way a streaming home page does it: the account's own feed first, starting with its
 * song shelf that is made for the listener (Quick picks, Listen again, anything named "for you"), then the other
 * songs on the feed, then the personal shelves (Discover Weekly, the "because you listened" feeds, quick picks).
 * One song shows once, songs and artists the listener has said no to are left out, and music videos are skipped.
 */
internal fun recommendedSongs(
    shelves: List<HomeShelf>,
    curation: MusicCuration,
    blocked: MusicBlockedTaste,
    limit: Int = MusicHomeRecommendedCount,
): List<Song> {
    fun HomeShelf.songs(): List<Song> = items.mapNotNull { item ->
        val id = item.videoId?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        if (item.isVideo || item.title.isBlank() || item.isMixCard()) return@mapNotNull null
        Song(
            videoId = id,
            title = item.title,
            artist = InnertubeParser.artistFromSubtitle(item.subtitle),
            thumbnailUrl = item.thumbnailUrl ?: fallbackHomeCover(id),
        )
    }

    val feed = shelves.map { it to it.songs() }
    val preferred = feed.firstOrNull { (shelf, songs) ->
        songs.size >= 4 && RecommendedShelfWords.any { shelf.title.lowercase().contains(it) }
    }
    val ordered = buildList {
        preferred?.second?.let(::addAll)
        feed.forEach { (shelf, songs) -> if (shelf !== preferred?.first) addAll(songs) }
        addAll(curation.discoverWeekly?.tracks.orEmpty())
        curation.because.forEach { addAll(it.tracks) }
        curation.moreLike.forEach { addAll(it.songs) }
        addAll(curation.quickPicks)
    }
    return ordered
        .filter {
            !it.isVideo && it.videoId.isNotBlank() && it.title.isNotBlank() && !it.isMixOrCompilation() &&
                !blocked.blocks(it)
        }
        .distinctBy { it.videoId }
        .take(limit)
}

/**
 * The rows below the banner that Home draws, in the listener's order: the visible ones that have
 * something to show. Service shelves come from the feed, so they are already non-empty. The banner is
 * not in this list; it is drawn first whenever [MusicHomeRow.HERO] is on and has slides.
 */
internal fun visibleMusicHomeRows(
    config: MusicHomeRowConfig,
    content: MusicHomeContent,
): List<MusicHomeSettingsRow> = config.visibleSettingsRows().filter { entry ->
    when (entry) {
        is MusicHomeSettingsRow.Personal ->
            entry.row != MusicHomeRow.HERO && content.hasContent(entry.row)
        is MusicHomeSettingsRow.Service -> !duplicatesPersonalRow(entry.shelf.title, config, content)
    }
}

/**
 * YouTube's own "Recently played" shelf says what our Recently played row already says, so it is left out while that row
 * is on and has something to show.
 */
internal fun duplicatesPersonalRow(title: String, config: MusicHomeRowConfig, content: MusicHomeContent): Boolean =
    title.trim().equals("Recently played", ignoreCase = true) &&
        MusicHomeRow.RECENTS !in config.hidden && content.hasContent(MusicHomeRow.RECENTS)

/** A feed item that plays but is a mix, a playlist or a long compilation upload, not one song. */
internal fun ShelfItem.isMixOrCompilation(): Boolean =
    isMixCard() || CompilationTitle.containsMatchIn(title)

/** Whether the banner is drawn: it is switched on and at least one slide kind has something. */
internal fun musicHomeHeroShown(config: MusicHomeRowConfig, content: MusicHomeContent): Boolean =
    MusicHomeRow.HERO !in config.hidden && content.heroSlides.isNotEmpty()
