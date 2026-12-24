package com.nuvio.app.music

import com.nuvio.app.music.engine.data.model.SearchFilter
import com.nuvio.app.music.engine.data.model.Song
import com.nuvio.app.music.engine.data.sources.TrackMatcher
import java.text.Normalizer
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Finds the YouTube Music track for a song of another service (Apple Music, Tidal).
 *
 * Every search result is scored on title, artist, length and album, and a result is taken only when it scores high
 * enough. The search goes in steps and stops at the first that finds a good one:
 * songs for the cleaned title and artist, songs for the ISRC code, songs for a second wording, music videos, and last
 * the best of everything seen with a lower bar. A song that no step finds is left out instead of replaced by
 * whatever came first, so a playlist gets fewer wrong tracks and a list of the ones that were not found.
 */
internal object MusicImportMatcher {

    /** The song being looked for, as the service lists it. */
    class Wanted(
        val title: String,
        val artist: String,
        val album: String?,
        val durationSec: Double?,
        val isrc: String?,
    )

    fun wantedOf(track: ServiceTrack) = Wanted(
        title = track.title,
        artist = track.artist,
        album = track.album?.takeIf { it.isNotBlank() },
        durationSec = track.durationMs.takeIf { it > 0 }?.let { it / 1000.0 },
        isrc = track.isrc?.trim()?.takeIf { it.length >= 10 },
    )

    /**
     * Runs the steps with [search], which answers one query with the tracks it found, or an empty list when the
     * search could not be made. [strict] keeps to the steps that are sure of the title (no videos, no lower bar), for
     * a change that goes to a real account.
     */
    suspend fun find(wanted: Wanted, strict: Boolean = false, search: suspend (String, SearchFilter) -> List<Song>): Song? {
        val query = queryOf(wanted)

        val songs = scored(wanted, search(query, SearchFilter.SONGS))
        pick(wanted, songs, SONG_ACCEPT)?.let { return it }

        // the ISRC names one recording, so it finds a song whose title is written in another language or script
        wanted.isrc?.let { code ->
            val byCode = scored(wanted, search(code, SearchFilter.SONGS))
            pick(wanted, byCode, FALLBACK_ACCEPT)?.let { return it }
            val seconds = wanted.durationSec
            // the search answers a code it does not know with whatever it likes, so the length alone proves nothing
            byCode.firstOrNull { (song, _) ->
                !song.isVideo && seconds != null &&
                    secondsOf(song)?.let { abs(it - seconds) <= CLOSE_SECONDS + 2.0 } == true &&
                    plausible(wanted.title, wanted.artist, song)
            }?.first?.let { return it }
        }

        // a second wording: the title as it came, or the cleaned title with the album
        val second = secondQuery(wanted, query)
        val secondSongs = if (second != null) scored(wanted, search(second, SearchFilter.SONGS)) else emptyList()
        pick(wanted, secondSongs, SONG_ACCEPT)?.let { return it }

        val everything = songs + secondSongs
        if (!strict) {
            // some songs are only on YouTube as an upload
            val videos = scored(wanted, search(query, SearchFilter.VIDEOS))
            pick(wanted, videos, VIDEO_ACCEPT)?.let { return it }
            pick(wanted, everything, FALLBACK_ACCEPT)?.let { return it }
        }

        // the playback matcher reads titles in other scripts (kana against romaji) that the scoring above does not
        return TrackMatcher.best(
            // that matcher lets an equal length stand in for the artist, which is right for playback and wrong here
            everything.map { it.first }.filter { plausible(wanted.title, wanted.artist, it) },
            TrackMatcher.Target(wanted.title, wanted.artist, wanted.durationSec?.toInt(), wanted.album),
        )
    }

    private fun scored(wanted: Wanted, found: List<Song>): List<Pair<Song, Double>> =
        found.filter { it.videoId.isNotBlank() }.distinctBy { it.videoId }.map { it to score(wanted, it) }

    /**
     * The best result at or above [accept]. Results within a few seconds of the song's length are looked at first,
     * since a live, sped-up or extended take runs a different length.
     */
    internal fun pick(wanted: Wanted, scored: List<Pair<Song, Double>>, accept: Double): Song? {
        val seconds = wanted.durationSec
        if (seconds != null) {
            scored.filter { (song, _) -> secondsOf(song)?.let { abs(it - seconds) <= CLOSE_SECONDS } == true }
                .maxByOrNull { it.second }
                ?.takeIf { it.second >= accept }
                ?.let { return it.first }
        }
        return scored.maxByOrNull { it.second }?.takeIf { it.second >= accept }?.first
    }

    internal fun queryOf(wanted: Wanted): String =
        "${cleanTitle(wanted.title)} ${artistsOf(wanted.artist).firstOrNull().orEmpty()}".trim()

    private fun secondQuery(wanted: Wanted, first: String): String? {
        val raw = "${wanted.title} ${artistsOf(wanted.artist).firstOrNull().orEmpty()}".trim()
        if (raw.isNotBlank() && !raw.equals(first, ignoreCase = true)) return raw
        val album = wanted.album?.trim()?.takeIf { it.isNotBlank() && !it.equals(wanted.title, ignoreCase = true) }
        return album?.let { "${cleanTitle(wanted.title)} $it".trim() }
    }

    /** How well [candidate] fits [wanted]; 0 when the titles are too far apart to be the same song. */
    internal fun score(wanted: Wanted, candidate: Song): Double {
        val wantedTitle = normalizedTitle(wanted.title)
        val candidateTitle = normalizedTitle(candidate.title)
        var titleScore = similarity(wantedTitle, candidateTitle)

        val wantedArtists = artistsOf(wanted.artist).map(::fold).filter { it.isNotEmpty() }
        val candidateArtists = artistsOf(candidate.artist).map(::fold).filter { it.isNotEmpty() }
        var artistScore = if (wantedArtists.isEmpty()) 0.5 else wantedArtists.maxOf { name ->
            candidateArtists.maxOfOrNull { similarity(name, it) } ?: 0.0
        }

        // an upload is often titled "artist - title (official video)"
        if (artistScore < 0.6 && wantedArtists.any { it.isNotEmpty() && candidateTitle.contains(it) }) {
            artistScore = 0.8
            val stripped = wantedArtists.fold(candidateTitle) { text, name -> text.replace(name, " ") }.trim()
            titleScore = max(titleScore, similarity(wantedTitle, stripped))
        }
        if (titleScore < MIN_TITLE) return 0.0
        // the same title by somebody else is another song, however well its length fits
        if (wantedArtists.isNotEmpty() && artistScore < MIN_ARTIST) return 0.0

        // a remix, live or stage take that was not asked for is another song. Whole words on the raw titles, because
        // cleaning drops some markers and "live" sits inside "alive".
        val rawWanted = " ${fold(wanted.title)} "
        val rawCandidate = " ${fold(candidate.title)} "
        val versionPenalty = VERSION_WORDS.count { word ->
            rawCandidate.contains(" $word ") != rawWanted.contains(" $word ")
        } * VERSION_PENALTY

        return titleScore * 0.5 + artistScore * 0.25 + durationScore(wanted.durationSec, secondsOf(candidate)) * 0.25 +
            albumScore(wanted.album, candidate.albumName) + uploadScore(candidate) - versionPenalty
    }

    /**
     * Whether [song] can be the track [title] by [artist] at all: the same artist, or names in different scripts that
     * cannot be compared, in which case the titles must agree or be in different scripts too.
     */
    internal fun plausible(title: String, artist: String, song: Song): Boolean {
        val wanted = artistsOf(artist).map(::fold).filter { it.isNotEmpty() }
        if (wanted.isEmpty()) return true
        val found = artistsOf(song.artist).map(::fold).filter { it.isNotEmpty() }
        if (wanted.any { name -> found.any { similarity(name, it) >= MIN_ARTIST } }) return true
        val songTitle = normalizedTitle(song.title)
        if (wanted.any { songTitle.contains(it) }) return true
        if (isLatin(artist) == isLatin(song.artist)) return false
        return isLatin(title) != isLatin(song.title) || similarity(normalizedTitle(title), songTitle) >= MIN_TITLE
    }

    /** The best of [found] for a track known only by name, or null when none of them is that song. */
    fun bestByName(title: String, artist: String, found: List<Song>): Song? {
        val wanted = Wanted(title, artist, album = null, durationSec = null, isrc = null)
        return pick(wanted, scored(wanted, found), FALLBACK_ACCEPT)
            // a title in another script cannot be compared, so the artist and the order of the search decide
            ?: found.firstOrNull { it.videoId.isNotBlank() && isLatin(title) != isLatin(it.title) && plausible(title, artist, it) }
    }

    private fun isLatin(text: String): Boolean =
        text.none { it.isLetter() && Character.UnicodeScript.of(it.code) != Character.UnicodeScript.LATIN }

    /** A small lift for the same album, and a penalty for a live album the song is not from. */
    private fun albumScore(wantedAlbum: String?, candidateAlbum: String?): Double {
        if (candidateAlbum.isNullOrBlank()) return 0.0
        val candidate = " ${fold(candidateAlbum)} "
        val wanted = " ${fold(wantedAlbum.orEmpty())} "
        if (LIVE_ALBUM_WORDS.any { candidate.contains(" $it ") && !wanted.contains(" $it ") }) return -VERSION_PENALTY
        if (wantedAlbum.isNullOrBlank()) return 0.0
        return if (similarity(wanted.trim(), candidate.trim()) >= 0.8) 0.05 else 0.0
    }

    /** The artist's own audio is the album version; a fan upload often is not. */
    private fun uploadScore(candidate: Song): Double = when {
        candidate.isVideo -> -0.08
        candidate.albumName != null -> 0.05
        else -> 0.0
    }

    private fun durationScore(wantedSec: Double?, candidateSec: Double?): Double {
        if (wantedSec == null || wantedSec <= 0 || candidateSec == null || candidateSec <= 0) return 0.5
        val gap = abs(wantedSec - candidateSec)
        return when {
            gap <= CLOSE_SECONDS -> 1.0
            gap <= 8 -> 0.6
            gap <= 20 -> 0.1
            gap <= 60 -> -0.3
            else -> -1.0
        }
    }

    private fun secondsOf(song: Song): Double? = TrackMatcher.secondsOf(song.durationText)?.toDouble()

    // ── Text ────────────────────────────────────────────────────────────────

    internal fun artistsOf(artist: String): List<String> =
        artist.replace('\u00A0', ' ').split(ARTIST_SPLIT).map { it.trim() }.filter { it.isNotEmpty() }

    /** The title without the brackets and tails that only describe the release. */
    internal fun cleanTitle(title: String): String =
        title.replace(BRACKET_NOISE, " ").replace(DASH_TAIL, "").replace(FEAT_TAIL, "")
            .replace(SPACES, " ").trim().ifEmpty { title }

    private fun normalizedTitle(title: String) = fold(cleanTitle(title))

    /** Lower case, accents removed, anything that is not a letter or a number turned into a space. */
    internal fun fold(text: String): String {
        val plain = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFKD).replace(MARKS, "")
        return plain.replace(NOT_WORD, " ").trim()
    }

    /** The best of word overlap, spelling distance and one title holding the other, so reordered words and scripts without spaces both score fairly. */
    internal fun similarity(a: String, b: String): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        if (a == b) return 1.0
        val wordsA = a.split(' ').toSet()
        val wordsB = b.split(' ').toSet()
        val shared = wordsA.intersect(wordsB).size
        val overlap = shared.toDouble() / (wordsA.size + wordsB.size - shared)
        val compactA = a.replace(" ", "")
        val compactB = b.replace(" ", "")
        val spelling = 1.0 - distance(compactA, compactB).toDouble() / max(compactA.length, compactB.length)
        val holds = compactA.length >= 3 && compactB.length >= 3 &&
            (compactA.contains(compactB) || compactB.contains(compactA))
        return maxOf(overlap, spelling, if (holds) 0.8 else 0.0)
    }

    private fun distance(a: String, b: String): Int {
        if (a.length > 200 || b.length > 200) return max(a.length, b.length) - min(a.length, b.length)
        var previous = IntArray(b.length + 1) { it }
        var current = IntArray(b.length + 1)
        for (i in 1..a.length) {
            current[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                current[j] = minOf(current[j - 1] + 1, previous[j] + 1, previous[j - 1] + cost)
            }
            val swap = previous; previous = current; current = swap
        }
        return previous[b.length]
    }

    // ── Numbers and words ───────────────────────────────────────────────────

    private const val SONG_ACCEPT = 0.62
    private const val VIDEO_ACCEPT = 0.7
    private const val FALLBACK_ACCEPT = 0.5
    private const val MIN_TITLE = 0.6

    /** How alike two artist names must be to be the same act. */
    private const val MIN_ARTIST = 0.6
    private const val VERSION_PENALTY = 0.3

    /** Within this many seconds of the song's length, a result is taken to be the same recording. */
    internal const val CLOSE_SECONDS = 3.0

    private val VERSION_WORDS = listOf(
        "remix", "live", "instrumental", "inst", "acoustic", "karaoke", "cover", "sped up", "slowed",
        "nightcore", "reverb", "8d", "stage", "dance practice", "practice", "performance", "fancam",
        "concert", "rehearsal", "reaction", "1 hour", "hour", "loop", "extended",
        "japanese", "korean", "english", "chinese",
    )
    private val LIVE_ALBUM_WORDS = listOf("live", "tour", "concert", "unplugged", "session", "sessions")

    private val BRACKET_NOISE = Regex(
        "[(\\[][^)\\]]*\\b(feat|ft|with|remaster|remastered|version|edit|mono|stereo|deluxe|explicit|clean|bonus|from|official|audio|video|lyrics?|visuali[sz]er|hd|hq|4k)\\b[^)\\]]*[)\\]]",
        RegexOption.IGNORE_CASE,
    )
    private val DASH_TAIL = Regex(
        "\\s[-\u2013\u2014]\\s.*(remaster|version|edit|mono|stereo|mix\\b|from |live at|bonus).*$",
        RegexOption.IGNORE_CASE,
    )
    private val FEAT_TAIL = Regex("\\s(feat\\.?|ft\\.?|featuring)\\s.*$", RegexOption.IGNORE_CASE)
    private val ARTIST_SPLIT = Regex(
        "\\s*(,|&|;|/|\\sx\\s|\\sand\\s|\\sfeat\\.?\\s|\\sft\\.?\\s|\\sfeaturing\\s|\\swith\\s)\\s*",
        RegexOption.IGNORE_CASE,
    )
    private val SPACES = Regex("\\s+")
    private val NOT_WORD = Regex("[^\\p{L}\\p{N}]+")
    private val MARKS = Regex("\\p{M}+")
}
