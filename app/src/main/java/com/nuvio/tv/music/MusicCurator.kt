package com.nuvio.tv.music

import android.content.Context
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.model.BrowseType
import com.music.bitchord.data.model.MoodGenre
import com.music.bitchord.data.model.SearchFilter
import com.music.bitchord.data.model.SearchResult
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.sources.TrackMatcher
import com.music.bitchord.data.model.durationMillis
import com.nuvio.tv.music.MusicFilters.isUsable
import com.nuvio.tv.music.MusicFilters.isYouTubeTrack
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.IsoFields
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.exp
import kotlin.math.ln
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** A titled, playable set of tracks (a Daily Mix or Discover Weekly). */
data class MusicCuratedMix(
    val id: String,
    val name: String,
    /** The artists the mix is mostly made of, lead first. */
    val artists: List<String>,
    val tracks: List<Song>
)

/** A "Because you listened to…" row. [coverUrl] is the cover of the song it grew out of. */
data class MusicCuratedFeed(
    val title: String,
    val tracks: List<Song>,
    val coverUrl: String? = null
)

/**
 * A genre row: the songs of one YouTube Music genre tile. [isNew] marks the genre the listener does not
 * play yet, which the Home shows as "New to you" rather than "Because you listen to".
 */
data class MusicCuratedGenre(
    val name: String,
    val isNew: Boolean,
    val tracks: List<Song>
)

/** "More like <artist>": songs near the artist of a Daily Mix, without that artist's own songs. */
data class MusicHomeMoreLike(
    val artist: String,
    val avatarUrl: String?,
    val songs: List<Song>
)

private val CompilationTitle = Regex("""(?i)\b(playlist|compilation|full album)\b""")

/**
 * A "song" that is really a generated mix or a long compilation upload: its credit is a list of artists ending in
 * "and more", or its title says Playlist, Compilation or Full album. Such an item plays, but it is not a pick.
 */
internal fun Song.isMixOrCompilation(): Boolean =
    artist.trim().lowercase().endsWith("and more") || CompilationTitle.containsMatchIn(title)

/** An album or single from an artist page. The UI opens [browseId]. */
data class MusicRelease(
    val title: String,
    val artist: String,
    val year: Int?,
    val thumbnailUrl: String?,
    val browseId: String,
    val videoId: String?
)

/** A related artist from an artist page, opened as an artist circle. */
data class MusicRelatedArtist(
    val name: String,
    val browseId: String,
    val thumbnailUrl: String?
)

/**
 * Everything the personal Music tabs show, each piece with its own job:
 *  - Home: familiar music shaped around the listener (quick picks, daily mixes,
 *    on repeat, forgotten favourites, "because you listened to").
 *  - Discover: music that is new to the listener (Discover Weekly, Release Radar,
 *    fans also like).
 *  - Explore stays non-personal.
 */
data class MusicCuration(
    val quickPicks: List<Song> = emptyList(),
    val dailyMixes: List<MusicCuratedMix> = emptyList(),
    val musicVideos: List<Song> = emptyList(),
    val onRepeat: List<Song> = emptyList(),
    val forgotten: List<Song> = emptyList(),
    val because: List<MusicCuratedFeed> = emptyList(),
    /** "More like <artist>": other artists' songs from the radio of an artist the listener plays. */
    val moreLike: List<MusicHomeMoreLike> = emptyList(),
    val genreRows: List<MusicCuratedGenre> = emptyList(),
    val discoverWeekly: MusicCuratedMix? = null,
    val releaseRadar: List<MusicRelease> = emptyList(),
    val fansAlsoLike: List<MusicRelatedArtist> = emptyList(),
    val builtAtMs: Long = 0L,
    val fingerprint: String = ""
) {
    val isEmpty: Boolean
        get() = quickPicks.isEmpty() && dailyMixes.isEmpty() && musicVideos.isEmpty() &&
            onRepeat.isEmpty() && forgotten.isEmpty() && because.isEmpty() && genreRows.isEmpty() &&
            discoverWeekly == null &&
            releaseRadar.isEmpty() && fansAlsoLike.isEmpty()
}

/**
 * Builds the personal Home and Discover shelves from the local library, the local
 * listening history and a small number of YouTube Music radios/artist pages.
 *
 * This is a port of the desktop MusicCurator. The TV adaptation keeps the same
 * taste weights and section rules, but uses [Song]/[StoredPlaylist] and the TV's
 * [YtMusicRepository]. Nothing here touches the UI; the ViewModel decides when to
 * build, cache and show it.
 */
internal object MusicCurator {
    private const val DAY_MS = 86_400_000L
    private const val HOUR_MS = 3_600_000L
    private const val CACHE_FILE = "music_curation.json"

    /**
     * Bumped whenever the way shelves are chosen changes, so a curation saved by an
     * older build is rebuilt rather than shown. It is part of the fingerprint and the cache.
     */
    internal const val CURATION_VERSION = 4
    private const val QUICK_SALT = 17L
    private const val FALLBACK_LIMIT = 25

    /** Plays fade by this many days (to 1/e), and count for this long. */
    private const val PLAY_FADE_DAYS = 14.0
    private const val PLAY_WINDOW_DAYS = 90L

    /** The most an artist's likes and playlist songs can weigh together: a few plays outweigh a big import. */
    private const val LIBRARY_WEIGHT_CAP = 4.0

    /** "Because you listened to" rows and "More like" rows per build. */
    private const val BECAUSE_ROWS = 4
    private const val MORE_LIKE_ROWS = 4
    private const val TOP_ARTISTS = 8

    /** Home grows its rows again after this many skips or plays, or after half an hour if anything changed. */
    private const val SKIPS_TO_REFRESH = 2
    private const val PLAYS_TO_REFRESH = 4
    private const val MINUTE_MS = 60_000L

    /** Genre rows: songs per row, the fewest usable songs a row may show with, artists read, rows and tries. */
    private const val GENRE_SONGS = 12
    private const val GENRE_MIN_SONGS = 4
    private const val GENRE_ARTISTS = 12
    private const val GENRE_BECAUSE_ROWS = 3
    private const val GENRE_NEW_TRIES = 3
    private const val GENRE_SALT = 29L

    private val radioGate = Semaphore(4)
    private val pageGate = Semaphore(3)
    private val artistIdCache = ConcurrentHashMap<String, String>()

    internal data class ArtistTaste(val key: String, val name: String, val weight: Double)

    internal class Taste(
        val artists: List<ArtistTaste>,
        val weightOf: Map<String, Double>,
        val heard: Set<String>,
        val liked: Set<String>,
        /** The listener's own tracks per artist, strongest first. */
        val ownByArtist: Map<String, List<Song>>,
        /** Tracks to grow radios from, strongest first, one per artist. */
        val seeds: List<Song>,
        val artistIds: Map<String, String>,
        /** Per own track: how strongly the listener plays it (plays faded by age, plus a like bonus). */
        val ownScore: Map<String, Double>,
        /** The songs and artists kept off every shelf for this build. */
        val blocked: MusicBlockedTaste,
        val fingerprint: String
    )

    private data class ArtistOverview(
        val name: String,
        val avatarUrl: String?,
        val radio: com.music.bitchord.data.model.WatchTarget?,
        val releases: List<MusicRelease>,
        val related: List<MusicRelatedArtist>
    )

    private fun artistKey(song: Song): String =
        MusicFilters.normalizeArtistName(
            MusicFilters.splitArtistNames(song.artist).firstOrNull() ?: song.artist
        )

    private fun decay(lastPlayedMs: Long, now: Long, halfLifeDays: Double = 21.0): Double {
        if (lastPlayedMs <= 0L) return 0.5
        val days = (now - lastPlayedMs).coerceAtLeast(0L) / DAY_MS.toDouble()
        return exp(-days * 0.693 / halfLifeDays)
    }

    /**
     * How much one song's plays weigh: every play in the last 90 days, fading over two weeks, plus a little for plays
     * from before the play-by-play log ([olderPlays]), which only have the time of the last one.
     */
    internal fun playWeight(playTimes: List<Long>, olderPlays: Int, lastPlayedMs: Long, now: Long): Double {
        val recent = playTimes.sumOf { at ->
            val days = (now - at).coerceAtLeast(0L) / DAY_MS.toDouble()
            if (days > PLAY_WINDOW_DAYS) 0.0 else exp(-days / PLAY_FADE_DAYS)
        }
        return recent + 0.5 * olderPlays.coerceIn(0, 20) * decay(lastPlayedMs, now)
    }

    private val VideoTitle =
        Regex("""(?i)\b(video|visuali[sz]er|lyrics?|mv|m/v|live|concert|performance|trailer|interview)\b""")

    /**
     * Whether a song of the listener's own is really a video. Songs that came in through a YouTube account carry the
     * video mark even when they are plain song uploads, so for those the title decides.
     */
    internal fun Song.isRealVideo(): Boolean = isVideo && VideoTitle.containsMatchIn(title)

    private fun listenSong(track: MusicTrackListen): Song = Song(
        videoId = track.videoId,
        title = track.title,
        artist = track.artist,
        thumbnailUrl = thumbnailFor(track.videoId),
        artistId = track.artistId,
        isVideo = track.isVideo
    )

    internal fun buildTaste(
        liked: List<Song>,
        recents: List<Song>,
        playlists: List<StoredPlaylist>,
        blocked: MusicBlockedTaste = MusicTasteSignals.blocked()
    ): Taste {
        val now = System.currentTimeMillis()
        val weights = HashMap<String, Double>()
        val names = HashMap<String, String>()
        val artistIds = HashMap<String, String>()

        fun add(song: Song, weight: Double) {
            val key = artistKey(song)
            if (key.isBlank()) return
            weights[key] = (weights[key] ?: 0.0) + weight
            names.putIfAbsent(
                key,
                MusicFilters.cleanArtistName(
                    MusicFilters.splitArtistNames(song.artist).firstOrNull() ?: song.artist
                )
            )
            val id = song.artistId
                ?: song.artists.firstOrNull()?.browseId?.takeIf { it.isNotBlank() }
            if (!id.isNullOrBlank()) artistIds.putIfAbsent(key, id)
        }

        // Plays weigh most and fade over two weeks; likes and saves give a base.
        val listens = MusicListeningStore.topTracks(1_000)
        val playTimes = MusicListeningStore.listenEvents().groupBy({ it.videoId }, { it.timeMs })
        val playScore = listens.associate { track ->
            val times = playTimes[track.videoId].orEmpty()
            track.videoId to playWeight(times, track.plays - times.size, track.lastPlayedMs, now)
        }
        listens.forEach { track -> add(listenSong(track), 3.0 * (playScore[track.videoId] ?: 0.0)) }
        // Likes and playlists give a base that stops growing, so an artist with forty imported likes
        // does not outrank the one on repeat this week.
        val fromLibrary = HashMap<String, Double>()
        fun addLibrary(song: Song, weight: Double) {
            val key = artistKey(song)
            val had = fromLibrary[key] ?: 0.0
            val room = (LIBRARY_WEIGHT_CAP - had).coerceIn(0.0, weight)
            fromLibrary[key] = had + room
            add(song, room)
        }
        liked.forEachIndexed { index, song -> addLibrary(song, if (index < 50) 1.5 else 0.3) }
        playlists.forEach { playlist ->
            playlist.songs.forEach { stored -> addLibrary(stored.toSong(), 0.3) }
        }
        recents.take(20).forEach { add(it, 1.0) }

        // Artists the listener has told us to drop (or skipped too often) never anchor a shelf.
        val artists = weights.entries.sortedByDescending { it.value }
            .filter { it.key !in blocked.artistKeys }
            .map { ArtistTaste(it.key, names[it.key] ?: it.key, it.value) }

        val playlistSongs = playlists.flatMap { playlist -> playlist.songs.map { it.toSong() } }
        val own = (recents + liked + playlistSongs)
            .filter { it.isYouTubeTrack() }
            .filterNot { it.isRealVideo() }
            .filterNot { blocked.blocks(it) }
            .distinctBy { it.videoId }
        val likedIds = liked.mapTo(HashSet()) { it.videoId }
        val ownScore = HashMap<String, Double>()
        own.forEach { song ->
            ownScore[song.videoId] = (playScore[song.videoId] ?: 0.0) +
                if (song.videoId in likedIds) 0.5 else 0.0
        }
        val ownByArtist = own.groupBy(::artistKey).mapValues { (_, items) ->
            items.sortedByDescending { ownScore[it.videoId] ?: 0.0 }
        }

        // Seeds: most-played-lately tracks first, then fresh likes, one per artist.
        // With no listening history yet, the playlists the listener made stand in as the seed.
        val playlistSeeds = if (listens.isEmpty()) playlistSongs.filter { it.isYouTubeTrack() } else emptyList()
        val ownById = own.associateBy { it.videoId }
        val seedPool = listens.sortedByDescending { playScore[it.videoId] ?: 0.0 }
            .map { track -> ownById[track.videoId] ?: listenSong(track) } + recents + liked + playlistSeeds
        val seeds = seedPool.filter { !it.isRealVideo() && !MusicFilters.isVariant(it.title) && !blocked.blocks(it) }
            .distinctBy(::artistKey)
            .take(14)
        val heard = buildSet {
            addAll(MusicListeningStore.heardIds())
            own.forEach { add(it.videoId) }
        }
        val fingerprint = "${fingerprintHead(blocked.chosen)}${blocked.fingerprint}:" +
            artists.take(6).joinToString("|") { it.key } +
            "#" + seeds.take(4).joinToString("|") { it.videoId } +
            "#" + liked.size + "#" + playlists.sumOf { it.songs.size }
        return Taste(artists, weights, heard, likedIds, ownByArtist, seeds, artistIds, ownScore, blocked, fingerprint)
    }

    /** The part of a fingerprint whose change means the shelves must be rebuilt at once. */
    private fun fingerprintHead(chosen: Int): String = "v$CURATION_VERSION:$chosen:"

    /** Local-only fingerprint check, used by the ViewModel before rebuilding. */
    internal fun fingerprint(
        liked: List<StoredSong>,
        recents: List<StoredSong>,
        playlists: List<StoredPlaylist>
    ): String = buildTaste(
        liked.map { it.toSong() },
        recents.map { it.toSong() },
        playlists
    ).fingerprint

    private suspend fun radio(seed: Song): List<Song> = radioGate.withPermit {
        YtMusicRepository.radio(seed.videoId)
            .getOrNull()
            .orEmpty()
            .filter { it.videoId != seed.videoId && it.isUsable() }
            .distinctBy { it.videoId }
    }

    /** Songs close to [seed]: its related page, or its radio when it has none. */
    private suspend fun related(seed: Song): List<Song> = radioGate.withPermit {
        YtMusicRepository.relatedSongs(seed.videoId).getOrNull().orEmpty()
            .filter { it.videoId != seed.videoId && it.isUsable() }
            .distinctBy { it.videoId }
    }.ifEmpty { radio(seed) }

    private suspend fun artistIdFor(name: String): String? {
        val want = MusicFilters.normalizeArtistName(name)
        if (want.isBlank()) return null
        artistIdCache[want]?.let { return it }
        val page = YtMusicRepository.searchPage(name, SearchFilter.ARTISTS).getOrNull() ?: return null
        val id = page.rows
            .filterIsInstance<SearchResult.Browse>()
            .map { it.item }
            .firstOrNull {
                it.type == BrowseType.ARTIST &&
                    MusicFilters.normalizeArtistName(it.title) == want
            }
            ?.browseId
            ?.takeIf { it.isNotBlank() }
        if (id != null) artistIdCache[want] = id
        return id
    }

    private suspend fun artistOverview(name: String, knownId: String?): ArtistOverview? =
        pageGate.withPermit {
            val id = knownId?.takeIf { it.startsWith("UC") } ?: artistIdFor(name) ?: return@withPermit null
            val page = YtMusicRepository.artistLanding(id).getOrNull() ?: return@withPermit null
            val yearPattern = Regex("\\b(19|20)\\d{2}\\b")
            val releases = page.sections
                .filter { shelf ->
                    val title = shelf.title.lowercase()
                    "album" in title || "single" in title || " ep" in title || title.startsWith("ep")
                }
                // newest first: two of each kind, so one busy artist does not fill the row
                .flatMap { it.items.take(2) }
                .mapNotNull { item ->
                    val browseId = item.browseId?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    MusicRelease(
                        title = item.title,
                        artist = name,
                        year = yearPattern.find(item.subtitle)?.value?.toIntOrNull(),
                        thumbnailUrl = item.thumbnailUrl,
                        browseId = browseId,
                        videoId = item.videoId
                    )
                }
                .distinctBy { it.browseId }
            val related = page.sections
                .filter { shelf ->
                    val title = shelf.title.lowercase()
                    "also like" in title || "similar" in title || "related" in title
                }
                .flatMap { it.items }
                .mapNotNull { item ->
                    val relatedId = item.browseId?.takeIf { it.startsWith("UC") } ?: return@mapNotNull null
                    MusicRelatedArtist(item.title, relatedId, item.thumbnailUrl)
                }
                .distinctBy { it.browseId }
            ArtistOverview(name, page.thumbnailUrl, page.radio, releases, related)
        }

    /** Picks up to [limit] items, at most [perArtist] per artist, skipping same-song duplicates. */
    private fun pick(
        pool: List<Song>,
        limit: Int,
        perArtist: Int,
        used: MutableSet<String>,
        exclude: (Song) -> Boolean = { false }
    ): List<Song> {
        val out = ArrayList<Song>()
        val perArtistCount = HashMap<String, Int>()
        for (item in pool) {
            if (out.size >= limit) break
            if (item.videoId in used || exclude(item)) continue
            if (out.any { MusicFilters.sameSong(it, item) }) continue
            val key = artistKey(item)
            if ((perArtistCount[key] ?: 0) >= perArtist) continue
            perArtistCount[key] = (perArtistCount[key] ?: 0) + 1
            out += item
            used += item.videoId
        }
        return out
    }

    /**
     * About three songs that are new to the listener for every one they know, so a row still feels like theirs.
     * Earlier songs of [pool] are likelier picks, and a new one always leads when there is one.
     */
    internal fun freshWithFamiliar(
        pool: List<Song>,
        heard: Set<String>,
        limit: Int,
        perArtist: Int,
        used: MutableSet<String>,
        random: Random
    ): List<Song> {
        val (known, fresh) = pool.partition { it.videoId in heard }
        val familiar = minOf((limit / 4).coerceAtLeast(1), known.size)
        val picked = pick(rankWeighted(fresh.take(limit * 2), random), limit - familiar, perArtist, used)
        val own = pick(known.shuffled(random), familiar, perArtist, used)
        return picked.take(1) + (picked.drop(1) + own).shuffled(random)
    }

    /** Alternates between lists: a1, b1, c1, a2, b2… */
    private fun <T> interleave(vararg lists: List<T>): List<T> {
        val out = ArrayList<T>()
        val max = lists.maxOfOrNull { it.size } ?: 0
        for (i in 0 until max) lists.forEach { list -> list.getOrNull(i)?.let(out::add) }
        return out
    }

    /**
     * A random order in which a heavier item is likelier to come first but never certain to.
     * Each item gets the key ln(u) / weight with a uniform u (Efraimidis-Spirakis style), and
     * the keys are sorted high to low. Seeding [random] makes the order repeatable.
     *
     * Adapted from Mochy Music (https://github.com/realidkroo/Mochy-Music), GPL-3.0.
     */
    internal fun <T> weightedOrder(items: List<T>, weight: (T) -> Double, random: Random): List<T> =
        items.map { item ->
            item to ln(random.nextDouble(1e-9, 1.0)) / weight(item).coerceAtLeast(1e-6)
        }.sortedByDescending { it.second }.map { it.first }

    /** A ranked list shuffled with earlier ranks weighted heavier. */
    internal fun <T> rankWeighted(ranked: List<T>, random: Random): List<T> =
        weightedOrder(ranked.withIndex().toList(), { (ranked.size - it.index).toDouble() }, random)
            .map { it.value }

    /** Forgotten favourites: the longer since a play, the likelier to surface, capped at a year. */
    private fun forgottenWeight(lastPlayedMs: Long, now: Long): Double {
        val days = ((now - lastPlayedMs).coerceAtLeast(0L) / DAY_MS.toDouble()).coerceAtMost(365.0)
        return 1.0 + days / 30.0
    }

    /**
     * Songs to keep playing when the radio comes back empty: songs by the seed's artists in
     * the listener's library first, then recent plays, each group lightly shuffled.
     * [exclude] holds video ids already queued; blocked songs and the seed itself never return.
     *
     * Adapted from Mochy Music (https://github.com/realidkroo/Mochy-Music), GPL-3.0.
     */
    fun libraryAutoplayFallback(seed: Song, exclude: Set<String>): List<Song> {
        val library = (MusicLibrary.liked.value + MusicLibrary.playlists.value.flatMap { it.songs })
            .map { it.toSong() }
        val recents = MusicLibrary.recents.value.map { it.toSong() } +
            MusicListeningStore.recentlyPlayed(FALLBACK_LIMIT * 2).map { listenSong(it) }
        return fallbackCandidates(
            seedArtistKeys = MusicTasteSignals.creditedArtistKeys(seed).toSet(),
            seedVideoId = seed.videoId,
            library = library,
            recents = recents,
            blocked = MusicTasteSignals.blocked(),
            exclude = exclude,
            random = Random.Default
        )
    }

    /**
     * What autoplay adds from a radio: no videos, nothing blocked or already queued, no second version of a song that
     * just played, at most three songs per artist. Songs heard lately ([recent]) are left for last.
     */
    internal fun autoplayPicks(
        radio: List<Song>,
        queue: List<Song>,
        recent: Set<String>,
        blocked: MusicBlockedTaste,
        limit: Int = FALLBACK_LIMIT
    ): List<Song> {
        val queued = queue.mapTo(HashSet()) { it.videoId }
        val justPlayed = queue.takeLast(15)
        val usable = radio.filter { song ->
            !song.isVideo && song.isUsable() && song.videoId !in queued && !blocked.blocks(song) &&
                justPlayed.none { MusicFilters.sameSong(it, song) &&
                    (artistKey(it) == artistKey(song) || TrackMatcher.sharesArtist(it.artist, song.artist)) }
        }.distinctBy { it.videoId }
        val (heardLately, rest) = usable.partition { it.videoId in recent }
        return pick(rest + heardLately, limit, 3, HashSet())
    }

    /** The pure part of [libraryAutoplayFallback]. */
    internal fun fallbackCandidates(
        seedArtistKeys: Set<String>,
        seedVideoId: String,
        library: List<Song>,
        recents: List<Song>,
        blocked: MusicBlockedTaste,
        exclude: Set<String>,
        random: Random,
        limit: Int = FALLBACK_LIMIT
    ): List<Song> {
        fun usable(song: Song): Boolean =
            !song.isRealVideo() && song.isUsable() && song.videoId != seedVideoId &&
                song.videoId !in exclude && !blocked.blocks(song)
        val byArtist = library.filter { song ->
            usable(song) && MusicTasteSignals.creditedArtistKeys(song).any { it in seedArtistKeys }
        }
        val recent = recents.filter(::usable)
        return (byArtist.shuffled(random) + recent.shuffled(random))
            .distinctBy { it.videoId }
            .take(limit)
    }

    /**
     * The genre rows for the Home: up to [GENRE_BECAUSE_ROWS] "because you listen to" genres, ranked by the
     * listener's top artists, then one genre the listener does not play yet, picked once a day. Empty while
     * offline or with Data saver on. A genre whose tile has too few usable songs is left out.
     */
    private suspend fun genreRowsFor(
        artists: List<ArtistTaste>,
        blocked: MusicBlockedTaste,
        daySeed: Long
    ): List<MusicCuratedGenre> {
        if (!MusicGenres.lookupsAllowed()) return emptyList()
        val tiles = MusicGenres.genreTiles()
        if (tiles.isEmpty()) return emptyList()
        val titles = tiles.map { it.title }
        val matched: List<Pair<String, Double>> = coroutineScope {
            artists.take(GENRE_ARTISTS).map { artist ->
                async {
                    val genre = MusicGenres.artistGenre(artist.name) ?: return@async null
                    MusicGenres.matchTile(genre, titles)?.let { title -> title to artist.weight }
                }
            }.awaitAll().filterNotNull()
        }
        val byTitle = tiles.associateBy { it.title }
        val because = MusicGenres.rankByWeight(matched, GENRE_BECAUSE_ROWS).mapNotNull { title ->
            val tile = byTitle[title] ?: return@mapNotNull null
            genreTracks(tile, blocked)?.let { MusicCuratedGenre(tile.title, isNew = false, tracks = it) }
        }
        val played = matched.mapTo(HashSet()) { it.first }
        val fresh = tiles.filter { it.title !in played }
            .shuffled(Random(daySeed * 31 + GENRE_SALT))
        var newGenre: MusicCuratedGenre? = null
        for (tile in fresh.take(GENRE_NEW_TRIES)) {
            val tracks = genreTracks(tile, blocked) ?: continue
            newGenre = MusicCuratedGenre(tile.title, isNew = true, tracks = tracks)
            break
        }
        return because + listOfNotNull(newGenre)
    }

    /** The usable songs on a genre tile's page, or null when there are fewer than [GENRE_MIN_SONGS]. */
    private suspend fun genreTracks(tile: MoodGenre, blocked: MusicBlockedTaste): List<Song>? {
        val shelves = YtMusicRepository.moodGenreShelves(tile.browseId, tile.params).getOrNull() ?: return null
        val songs = shelves.flatMap { it.items }
            .filter { !it.isVideo }
            .mapNotNull { item ->
                val id = item.videoId?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                Song(
                    videoId = id,
                    title = item.title,
                    artist = MusicFilters.cleanArtistName(item.subtitle),
                    thumbnailUrl = item.thumbnailUrl ?: thumbnailFor(id)
                )
            }
        return genreShelfSongs(songs, blocked).takeIf { it.size >= GENRE_MIN_SONGS }
    }

    /** The pure part of a genre row: no videos, nothing blocked, at most two songs per artist. */
    internal fun genreShelfSongs(
        pool: List<Song>,
        blocked: MusicBlockedTaste,
        limit: Int = GENRE_SONGS
    ): List<Song> = pick(
        pool.filter { !it.isVideo && it.isUsable() && !blocked.blocks(it) }.distinctBy { it.videoId },
        limit = limit,
        perArtist = 2,
        used = HashSet()
    )

    private fun thumbnailFor(videoId: String) = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"

    /**
     * Builds every personal shelf. [blocked] is the skip memory and don't-recommend list in
     * force; by default it is read from [MusicTasteSignals] when the build starts.
     */
    internal suspend fun build(
        likedStored: List<StoredSong>,
        recentsStored: List<StoredSong>,
        playlists: List<StoredPlaylist>,
        blocked: MusicBlockedTaste = MusicTasteSignals.blocked()
    ): MusicCuration = withContext(Dispatchers.IO) {
        val liked = likedStored.map { it.toSong() }
        val recents = recentsStored.map { it.toSong() }
        val taste = buildTaste(liked, recents, playlists, blocked)
        if (taste.artists.isEmpty()) return@withContext MusicCuration()

        val today = LocalDate.now()
        val daySeed = today.toEpochDay()
        val weekSeed = today.get(IsoFields.WEEK_BASED_YEAR) * 100L +
            today.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)
        // Quick picks reshuffle once a day and stay put within it, whatever the taste does.
        val quickRandom = Random(daySeed * 31 + QUICK_SALT)
        val weekRandom = Random(weekSeed * 31 + taste.artists.take(3).joinToString().hashCode())
        val now = System.currentTimeMillis()
        // The recommendation rows grow anew with each build; the mixes keep still for the day.
        val rowRandom = Random(now)

        // ---- Network: song radios for the top seeds, artist pages for the top artists.
        val anchors = taste.artists.take(4)
        val anchorSeeds = anchors.mapNotNull { artist -> taste.ownByArtist[artist.key]?.firstOrNull() }
        // Quick seeds are drawn from the ranked seeds, so a refresh does not always grow from the same three.
        val quickSeeds = rankWeighted(taste.seeds, quickRandom).take(3)
        // Songs the "because" rows grow from: stronger ones are likelier, and the last song played may be one.
        val lastPlayedSong = recents.firstOrNull { !it.isRealVideo() && it.isUsable() && !blocked.blocks(it) }
        val becauseSeeds = rankWeighted((taste.seeds + listOfNotNull(lastPlayedSong)).distinctBy { it.videoId }, rowRandom)
            .distinctBy(::artistKey)
            .take(BECAUSE_ROWS)
        // Edge seeds: liked songs by artists the listener barely plays, so Discover
        // Weekly reaches past the usual circle. Rotates weekly.
        val edgeSeeds = liked.filter {
            !it.isRealVideo() && (taste.weightOf[artistKey(it)] ?: 0.0) < 3.0 && it.isUsable() && !blocked.blocks(it)
        }.shuffled(weekRandom).distinctBy(::artistKey).take(2)
        val radioSeeds = (quickSeeds + anchorSeeds + edgeSeeds).distinctBy { it.videoId }

        val (radios, overviews, relatedSongs) = coroutineScope {
            val relatedJobs = becauseSeeds.map { seed ->
                async { runCatching { related(seed) }.getOrDefault(emptyList()) }
            }
            val radioJobs = radioSeeds.associate { seed ->
                seed.videoId to async { runCatching { radio(seed) }.getOrDefault(emptyList()) }
            }
            val overviewJobs = taste.artists.take(TOP_ARTISTS).map { artist ->
                async {
                    runCatching {
                        artistOverview(artist.name, taste.artistIds[artist.key])
                    }.getOrNull()
                }
            }
            Triple(
                radioJobs.mapValues { it.value.await() },
                overviewJobs.awaitAll().filterNotNull(),
                relatedJobs.awaitAll()
            )
        }
        // The radios of some of the top artists: who else their listeners play.
        val artistRadios = coroutineScope {
            weightedOrder(overviews.filter { it.radio != null }, { artist ->
                taste.weightOf[MusicFilters.normalizeArtistName(artist.name)] ?: 1.0
            }, rowRandom).take(MORE_LIKE_ROWS).map { artist ->
                async {
                    artist to radioGate.withPermit {
                        artist.radio?.let { YtMusicRepository.watchQueue(it).getOrNull() }.orEmpty()
                    }
                }
            }.awaitAll()
        }
        // Shelf-level filtering: blocked songs and artists leave every radio before any shelf sees them.
        val allowedRadios = radios.mapValues { (_, tracks) -> tracks.filterNot { blocked.blocks(it) } }
        val musicVideos = allowedRadios.values.asSequence()
            .flatten()
            .filter { it.isVideo && it.isUsable() }
            .distinctBy { it.videoId }
            .take(24)
            .toList()
        val audioRadios = allowedRadios.mapValues { (_, tracks) -> tracks.filterNot { it.isVideo } }
        fun radioOf(seed: Song) = audioRadios[seed.videoId].orEmpty()
        // How many radios picked each song: a song several radios agree on is likelier to be picked.
        val songVotes = audioRadios.values.flatten().groupingBy { it.videoId }.eachCount()
        fun votesOf(song: Song): Double = 1.0 + (songVotes[song.videoId] ?: 0)
        fun ownWeightOf(song: Song): Double = 1.0 + (taste.ownScore[song.videoId] ?: 0.0)
        // An artist is known from being played or from more than one song in the library.
        val known = taste.weightOf.filterValues { it >= 1.0 }.keys +
            taste.ownByArtist.filterValues { it.size >= 2 }.keys
        val used = HashSet<String>()

        // ---- Home: Quick picks. Fresh songs from the top radios, laced with
        // the listener's own favourites; reshuffled daily, weighted by radio agreement.
        val quickPool = interleave(*quickSeeds.map { radioOf(it) }.toTypedArray())
        val freshQuick = pick(
            weightedOrder(quickPool, ::votesOf, quickRandom),
            limit = 12, perArtist = 2, used = used
        ) { it.videoId in taste.heard }
        val familiarQuick = pick(
            weightedOrder(
                taste.artists.take(8).flatMap { taste.ownByArtist[it.key].orEmpty().take(3) },
                ::ownWeightOf,
                quickRandom
            ),
            limit = 6, perArtist = 1, used = used
        )
        val quickPicks = interleave(freshQuick.take(9), familiarQuick).take(15)

        // ---- Home: Daily Mixes. One per top artist: their songs the listener
        // loves, songs by artists around them already known, and fresh radio tracks.
        val dailyMixes = anchors.mapIndexedNotNull { index, anchor ->
            val seed = taste.ownByArtist[anchor.key]?.firstOrNull() ?: return@mapIndexedNotNull null
            val mixRandom = Random(daySeed * 31 + anchor.key.hashCode())
            val pool = radioOf(seed)
            val own = pick(
                weightedOrder(taste.ownByArtist[anchor.key].orEmpty(), ::ownWeightOf, mixRandom),
                8, 8, used
            )
            val neighbours = pool.map(::artistKey)
                .filter { it in known && it != anchor.key }
                .distinct()
            val neighbourOwn = pick(
                weightedOrder(
                    neighbours.flatMap { taste.ownByArtist[it].orEmpty().take(2) },
                    ::ownWeightOf,
                    mixRandom
                ),
                8, 2, used
            )
            val fresh = pick(weightedOrder(pool, ::votesOf, mixRandom), 12, 2, used) { it.videoId in taste.heard }
            val tracks = interleave(own, fresh, neighbourOwn).take(30)
            if (tracks.size < 6) return@mapIndexedNotNull null
            val mixArtists = tracks.map {
                MusicFilters.cleanArtistName(
                    MusicFilters.splitArtistNames(it.artist).firstOrNull() ?: it.artist
                )
            }.filter { it.isNotBlank() }
                .groupingBy { it }.eachCount().entries
                .sortedByDescending { it.value }.map { it.key }
            MusicCuratedMix(
                id = "daily-${index + 1}",
                name = "Daily Mix ${index + 1}",
                artists = (listOf(anchor.name) +
                    mixArtists.filter { MusicFilters.normalizeArtistName(it) != anchor.key })
                    .take(4),
                tracks = tracks
            )
        }.mapIndexed { index, mix ->
            // Number the mixes that made it, so a skipped anchor leaves no gap.
            mix.copy(id = "daily-${index + 1}", name = "Daily Mix ${index + 1}")
        }

        // ---- Home: On repeat. What the listener played most in the last month.
        val ownById = (recents + liked + playlists.flatMap { playlist ->
            playlist.songs.map { it.toSong() }
        }).associateBy { it.videoId }
        val onRepeat = MusicListeningStore.topTracks(1_000)
            .filter { !listenSong(it).isRealVideo() && it.plays >= 2 && now - it.lastPlayedMs < 30 * DAY_MS }
            .filter { it.videoId !in used }
            .filterNot { blocked.blocks(listenSong(it)) }
            .sortedByDescending { it.plays }
            .take(20)
            .map { track -> ownById[track.videoId] ?: listenSong(track) }
        used += onRepeat.map { it.videoId }

        // ---- Home: Forgotten favourites. Liked a while ago, not played lately;
        // the longer it has been, the likelier it surfaces.
        val lastPlayed = MusicListeningStore.topTracks(1_000)
            .associate { it.videoId to it.lastPlayedMs }
        val forgotten = weightedOrder(
            liked.filterNot { it.isRealVideo() || it.isMixOrCompilation() }.drop(30)
                .filter { (lastPlayed[it.videoId] ?: 0L) < now - 45 * DAY_MS }
                .filter { it.videoId !in used && !blocked.blocks(it) },
            { forgottenWeight(lastPlayed[it.videoId] ?: 0L, now) },
            weekRandom
        )
            .distinctBy(::artistKey)
            .take(20)
        used += forgotten.map { it.videoId }

        // ---- Home: Because you listened to…
        val because = becauseSeeds.zip(relatedSongs).mapNotNull { (seed, near) ->
            val pool = near.filter { !it.isVideo && !blocked.blocks(it) }
            val items = freshWithFamiliar(pool, taste.heard, 12, 2, used, rowRandom)
            if (items.size < 4) {
                null
            } else {
                MusicCuratedFeed(
                    MusicFilters.cleanSongTitle(seed.title, seed.artist).ifBlank { seed.title },
                    items,
                    seed.thumbnailUrl
                )
            }
        }

        // ---- Home: More like <artist>. The artist's radio without the artist, one song per other artist.
        val moreLike = artistRadios.mapNotNull { (artist, radio) ->
            val key = MusicFilters.normalizeArtistName(artist.name)
            val others = radio.filter {
                !it.isVideo && it.isUsable() && !blocked.blocks(it) && key !in MusicTasteSignals.creditedArtistKeys(it)
            }
            freshWithFamiliar(others, taste.heard, 12, 1, used, rowRandom)
                .takeIf { it.size >= 4 }
                ?.let { MusicHomeMoreLike(artist.name, artist.avatarUrl, it) }
        }

        // ---- Discover: Discover Weekly. Songs never played, by artists the
        // listener does not already play, ranked by how many radios agree.
        val allRadio = audioRadios.values.flatten()
        val consensus = allRadio.groupingBy(::artistKey).eachCount()
        val discoverPool = allRadio
            .filter { it.videoId !in taste.heard && it.videoId !in taste.liked }
            .filter { (taste.weightOf[artistKey(it)] ?: 0.0) < 1.5 && (taste.ownByArtist[artistKey(it)]?.size ?: 0) < 2 }
            .distinctBy { it.videoId }
        // Weighted by how many radios agree on the artist, and a bonus for artists not yet known.
        val discoverTracks = pick(
            weightedOrder(
                discoverPool,
                { song ->
                    1.0 + (consensus[artistKey(song)] ?: 0) + if (artistKey(song) !in known) 1.0 else 0.0
                },
                weekRandom
            ),
            30, 2, HashSet(used)
        )
        val discoverWeekly = discoverTracks.takeIf { it.size >= 8 }?.let { tracks ->
            MusicCuratedMix(
                id = "discover-weekly-$weekSeed",
                name = "Discover Weekly",
                artists = tracks.map {
                    MusicFilters.cleanArtistName(
                        MusicFilters.splitArtistNames(it.artist).firstOrNull() ?: it.artist
                    )
                }.filter { it.isNotBlank() }.distinct().take(4),
                tracks = tracks
            )
        }

        // ---- Discover: Release Radar. Latest albums and singles from the top artists.
        val thisYear = today.year
        val releaseRadar = interleave(*overviews.map { it.releases }.toTypedArray())
            .filter { it.year == null || it.year >= thisYear - 1 }
            .sortedByDescending { it.year ?: 0 }
            .distinctBy { it.browseId }
            .take(20)

        // ---- Discover: Fans also like. Artists the listener's artists point to,
        // most-recommended first, excluding artists already known.
        val relatedCounts = overviews.flatMap { it.related }
            .groupingBy { it.browseId }.eachCount()
        val fansAlsoLike = overviews.flatMap { it.related }
            .distinctBy { it.browseId }
            .filter { MusicFilters.normalizeArtistName(it.name) !in known }
            .filter { MusicFilters.normalizeArtistName(it.name) !in blocked.artistKeys }
            .sortedByDescending { relatedCounts[it.browseId] ?: 0 }
            .take(15)

        // ---- Home: Genre rows. A genre comes from iTunes for each top artist (see MusicGenres), and the
        // genre's tile in YouTube Music's own grid supplies the songs. Any failure leaves the rows out.
        val genreRows = runCatching { genreRowsFor(taste.artists, blocked, daySeed) }.getOrDefault(emptyList())

        MusicCuration(
            quickPicks = quickPicks,
            dailyMixes = dailyMixes,
            musicVideos = musicVideos,
            onRepeat = onRepeat,
            forgotten = forgotten,
            because = because,
            moreLike = moreLike,
            genreRows = genreRows,
            discoverWeekly = discoverWeekly,
            releaseRadar = releaseRadar,
            fansAlsoLike = fansAlsoLike,
            builtAtMs = now,
            fingerprint = taste.fingerprint
        )
    }

    // ------------------------------------------------------------------
    // Disk cache: the last curation, shown instantly on the next launch.
    // ------------------------------------------------------------------

    @Serializable
    private data class CachedMix(
        val id: String,
        val name: String,
        val artists: List<String>,
        val tracks: List<StoredSong>
    )

    @Serializable
    private data class CachedFeed(
        val title: String,
        val tracks: List<StoredSong>,
        val coverUrl: String? = null
    )

    @Serializable
    private data class CachedGenreRow(
        val name: String,
        val isNew: Boolean = false,
        val tracks: List<StoredSong> = emptyList()
    )

    @Serializable
    private data class CachedRelease(
        val title: String,
        val artist: String,
        val year: Int? = null,
        val thumbnailUrl: String? = null,
        val browseId: String,
        val videoId: String? = null
    )

    @Serializable
    private data class CachedRelated(
        val name: String,
        val browseId: String,
        val thumbnailUrl: String? = null
    )

    @Serializable
    private data class CachedCuration(
        val version: Int = CURATION_VERSION,
        val quickPicks: List<StoredSong> = emptyList(),
        val dailyMixes: List<CachedMix> = emptyList(),
        val musicVideos: List<StoredSong> = emptyList(),
        val onRepeat: List<StoredSong> = emptyList(),
        val forgotten: List<StoredSong> = emptyList(),
        val because: List<CachedFeed> = emptyList(),
        val moreLike: List<CachedFeed> = emptyList(),
        val genreRows: List<CachedGenreRow> = emptyList(),
        val discoverWeekly: CachedMix? = null,
        val releaseRadar: List<CachedRelease> = emptyList(),
        val fansAlsoLike: List<CachedRelated> = emptyList(),
        val builtAtMs: Long = 0L,
        val fingerprint: String = ""
    )

    private val cacheJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
    }

    private fun cacheFile(context: Context, slot: String = MusicAccountData.slot.value) =
        File(context.filesDir, MusicAccountData.fileName(CACHE_FILE, slot))

    private fun Song.toCache(): StoredSong = StoredSong(
        videoId = videoId,
        title = title,
        artist = artist,
        thumbnailUrl = thumbnailUrl,
        durationText = durationText,
        artistId = artistId,
        albumId = albumId,
        albumName = albumName,
        isVideo = isVideo,
        localUri = localUri,
        localPath = localPath
    )

    private fun MusicCuratedMix.toCache() = CachedMix(
        id = id,
        name = name,
        artists = artists,
        tracks = tracks.map { it.toCache() }
    )

    private fun CachedMix.toMix() = MusicCuratedMix(
        id = id,
        name = name,
        artists = artists,
        tracks = tracks.map { it.toSong() }
    )

    /** The curation as the disk cache holds it. Rows added later default to empty, so an older cache still reads. */
    internal fun encodeCache(curation: MusicCuration): String {
        val cached = CachedCuration(
            version = CURATION_VERSION,
            quickPicks = curation.quickPicks.map { it.toCache() },
            dailyMixes = curation.dailyMixes.map { it.toCache() },
            musicVideos = curation.musicVideos.map { it.toCache() },
            onRepeat = curation.onRepeat.map { it.toCache() },
            forgotten = curation.forgotten.map { it.toCache() },
            because = curation.because.map { feed ->
                CachedFeed(feed.title, feed.tracks.map { it.toCache() }, feed.coverUrl)
            },
            moreLike = curation.moreLike.map { row ->
                CachedFeed(row.artist, row.songs.map { it.toCache() }, row.avatarUrl)
            },
            genreRows = curation.genreRows.map { row ->
                CachedGenreRow(row.name, row.isNew, row.tracks.map { it.toCache() })
            },
            discoverWeekly = curation.discoverWeekly?.toCache(),
            releaseRadar = curation.releaseRadar.map {
                CachedRelease(
                    it.title, it.artist, it.year, it.thumbnailUrl, it.browseId, it.videoId
                )
            },
            fansAlsoLike = curation.fansAlsoLike.map {
                CachedRelated(it.name, it.browseId, it.thumbnailUrl)
            },
            builtAtMs = curation.builtAtMs,
            fingerprint = curation.fingerprint
        )
        return cacheJson.encodeToString(cached)
    }

    /** The curation a cache holds, or null when it is unreadable or was built by another version. */
    internal fun decodeCache(text: String): MusicCuration? = runCatching {
        val cached = cacheJson.decodeFromString<CachedCuration>(text)
        if (cached.version != CURATION_VERSION) return null
        MusicCuration(
            quickPicks = cached.quickPicks.map { it.toSong() },
            dailyMixes = cached.dailyMixes.map { it.toMix() },
            musicVideos = cached.musicVideos.map { it.toSong() },
            onRepeat = cached.onRepeat.map { it.toSong() },
            forgotten = cached.forgotten.map { it.toSong() },
            because = cached.because.map { feed ->
                MusicCuratedFeed(feed.title, feed.tracks.map { it.toSong() }, feed.coverUrl)
            },
            moreLike = cached.moreLike.map { row ->
                MusicHomeMoreLike(row.title, row.coverUrl, row.tracks.map { it.toSong() })
            },
            genreRows = cached.genreRows.map { row ->
                MusicCuratedGenre(row.name, row.isNew, row.tracks.map { it.toSong() })
            },
            discoverWeekly = cached.discoverWeekly?.toMix(),
            releaseRadar = cached.releaseRadar.map {
                MusicRelease(
                    it.title, it.artist, it.year, it.thumbnailUrl, it.browseId, it.videoId
                )
            },
            fansAlsoLike = cached.fansAlsoLike.map {
                MusicRelatedArtist(it.name, it.browseId, it.thumbnailUrl)
            },
            builtAtMs = cached.builtAtMs,
            fingerprint = cached.fingerprint
        )
    }.getOrNull()

    fun loadCached(context: Context): MusicCuration? = runCatching {
        // The ViewModel reads the cache before it fingerprints taste, so the signals load here too.
        MusicTasteSignals.init(context)
        val file = cacheFile(context)
        if (!file.isFile) return null
        decodeCache(file.readText())
    }.getOrNull()

    /** Keeps [curation] for the account in [slot], the one it was built for. */
    fun save(context: Context, curation: MusicCuration, slot: String) = runCatching {
        val file = cacheFile(context, slot)
        val temp = File(file.parentFile, "${file.name}.tmp")
        temp.writeText(encodeCache(curation))
        if (!temp.renameTo(file)) {
            file.delete()
            temp.renameTo(file)
        }
    }

    fun clearCache(context: Context) {
        runCatching { cacheFile(context).delete() }
    }

    /** True when the cached curation is from a previous day or older than 6 hours. */
    fun isStale(curation: MusicCuration): Boolean {
        val built = curation.builtAtMs
        if (built <= 0L) return true
        val builtDay = Instant.ofEpochMilli(built).atZone(ZoneId.systemDefault()).toLocalDate()
        return builtDay != LocalDate.now() || System.currentTimeMillis() - built > 6 * HOUR_MS
    }

    /** [isStale] with what the listener has skipped and played since the build. */
    fun isStale(curation: MusicCuration, currentFingerprint: String): Boolean = isStale(curation) || tasteMoved(
        builtFingerprint = curation.fingerprint,
        currentFingerprint = currentFingerprint,
        empty = curation.isEmpty,
        ageMs = System.currentTimeMillis() - curation.builtAtMs,
        skips = MusicTasteSignals.skipsSince(curation.builtAtMs),
        plays = MusicListeningStore.recentlyPlayed(PLAYS_TO_REFRESH).count { it.lastPlayedMs > curation.builtAtMs }
    )

    /**
     * Whether the shelves should grow anew. A new "don't recommend" shows at once. Otherwise two skips or four plays
     * are enough, and any other change (a like, an import) waits half an hour, so Home does not reshuffle all the time.
     */
    internal fun tasteMoved(
        builtFingerprint: String,
        currentFingerprint: String,
        empty: Boolean,
        ageMs: Long,
        skips: Int,
        plays: Int
    ): Boolean {
        fun head(fingerprint: String) = fingerprint.split(':').take(2)
        if (head(builtFingerprint) != head(currentFingerprint)) return true
        if (ageMs >= MINUTE_MS && (skips >= SKIPS_TO_REFRESH || plays >= PLAYS_TO_REFRESH)) return true
        return builtFingerprint != currentFingerprint && (empty || ageMs >= 30 * MINUTE_MS)
    }
}


/**
 * This curation without children's music (see [MusicFilters.isKidsContent]); unchanged when the Hide children's
 * music setting is off. A mix led by a kids' artist, or left with too few songs, is dropped; other rows lose only
 * the songs, releases and artists that match.
 */
internal fun MusicCuration.withoutKids(): MusicCuration {
    if (!MusicSettings.hideKidsMusic.value) return this
    fun Song.kids() = MusicFilters.isKidsContent(title, artist)
    fun List<Song>.clean() = filterNot { it.kids() }
    fun MusicCuratedMix.clean(): MusicCuratedMix? {
        if (artists.any { MusicFilters.isKidsContent(it) } || MusicFilters.isKidsContent(name)) return null
        val kept = tracks.clean()
        return if (kept.size >= 4) copy(tracks = kept) else null
    }
    return copy(
        quickPicks = quickPicks.clean(),
        dailyMixes = dailyMixes.mapNotNull { it.clean() },
        musicVideos = musicVideos.clean(),
        onRepeat = onRepeat.clean(),
        forgotten = forgotten.clean(),
        because = because.mapNotNull { feed ->
            if (MusicFilters.isKidsContent(feed.title)) null
            else feed.tracks.clean().takeIf { it.size >= 4 }?.let { feed.copy(tracks = it) }
        },
        moreLike = moreLike.mapNotNull { row ->
            if (MusicFilters.isKidsContent(row.artist)) null
            else row.songs.clean().takeIf { it.size >= 4 }?.let { row.copy(songs = it) }
        },
        discoverWeekly = discoverWeekly?.clean(),
        releaseRadar = releaseRadar.filterNot { MusicFilters.isKidsContent(it.title, it.artist) },
        fansAlsoLike = fansAlsoLike.filterNot { MusicFilters.isKidsContent(it.name) },
        genreRows = genreRows.mapNotNull { row ->
            if (MusicFilters.isKidsContent(row.name)) null
            else row.tracks.clean().takeIf { it.size >= 4 }?.let { row.copy(tracks = it) }
        },
    )
}
