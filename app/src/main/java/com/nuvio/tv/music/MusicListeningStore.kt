package com.nuvio.tv.music

import android.content.Context
import android.content.SharedPreferences
import java.io.File
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.durationMillis
import com.nuvio.tv.music.MusicFilters.isYouTubeTrack
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

@Serializable
internal data class MusicTrackListen(
    val videoId: String,
    val title: String,
    val artist: String,
    val artistId: String? = null,
    val isVideo: Boolean = false,
    val plays: Int = 1,
    val lastPlayedMs: Long = 0L
)

@Serializable
internal data class MusicArtistListen(
    val normalized: String,
    val name: String,
    val artistId: String? = null,
    val plays: Int = 1,
    val lastPlayedMs: Long = 0L
)

/**
 * One local calendar day of listening. [day] is the day number since 1970-01-01 in the TV's time
 * zone. [plays] counts finished listens; [estimatedMs] credits each of them with the full track length
 * (the only time known when a play is counted); [heardMs] is the time actually played, when the player
 * reports it through [MusicListeningStore.recordListenedTime]. Both time fields default to 0, so history
 * saved before they existed still loads.
 */
@Serializable
internal data class MusicDayListen(
    val day: Long,
    val plays: Int = 0,
    val estimatedMs: Long = 0L,
    val heardMs: Long = 0L
)

@Serializable
private data class MusicListeningPayload(
    val tracks: List<MusicTrackListen> = emptyList(),
    val artists: List<MusicArtistListen> = emptyList(),
    val days: List<MusicDayListen> = emptyList()
)

/** The pure part of the per-day listening history. */
internal object MusicListeningDays {
    const val DAY_MS = 86_400_000L

    /** How many days of history are kept. */
    const val KEEP_DAYS = 400

    /** Credited to a play whose track length is unknown. */
    const val DEFAULT_TRACK_MS = 210_000L

    /** A longer "track" than this is credited as this long. */
    const val MAX_TRACK_MS = 20 * 60_000L

    /** The day number of [timeMs] in a zone that is [offsetMs] ahead of UTC. */
    fun dayNumber(timeMs: Long, offsetMs: Int): Long = Math.floorDiv(timeMs + offsetMs, DAY_MS)

    /** The day number of [timeMs] in the phone's current time zone. */
    fun localDayNumber(timeMs: Long): Long =
        dayNumber(timeMs, java.util.TimeZone.getDefault().getOffset(timeMs))

    /** What a counted play is credited with when only the track length is known. */
    fun estimateFor(trackLengthMs: Long): Long =
        if (trackLengthMs > 0L) trackLengthMs.coerceAtMost(MAX_TRACK_MS) else DEFAULT_TRACK_MS

    /** The time shown for [entry]: the time actually heard when it is known, else the estimate. */
    fun effectiveMs(entry: MusicDayListen): Long =
        if (entry.heardMs > 0L) entry.heardMs else entry.estimatedMs

    /**
     * [days] with the given amounts added to [day], oldest first. Days older than [keepDays] before
     * the newest one are dropped. Negative amounts are ignored.
     */
    fun add(
        days: List<MusicDayListen>,
        day: Long,
        plays: Int,
        estimatedMs: Long,
        heardMs: Long,
        keepDays: Int = KEEP_DAYS
    ): List<MusicDayListen> {
        val existing = days.firstOrNull { it.day == day } ?: MusicDayListen(day)
        val updated = existing.copy(
            plays = existing.plays + plays.coerceAtLeast(0),
            estimatedMs = existing.estimatedMs + estimatedMs.coerceAtLeast(0L),
            heardMs = existing.heardMs + heardMs.coerceAtLeast(0L)
        )
        val merged = (days.filterNot { it.day == day } + updated).sortedBy { it.day }
        val newest = merged.last().day
        return merged.filter { it.day > newest - keepDays }
    }
}

/**
 * Local play history for the Music curator.
 *
 * A play is counted only after the listener has actually heard the track: 30 seconds,
 * or half of a shorter track. Skipping through a queue therefore does not skew the
 * taste profile. The history stays on the device and is not uploaded as a list. When building
 * recommendations, the curator requests YouTube Music radios for selected track IDs and artist
 * pages/searches for selected artist names.
 */
internal object MusicListeningStore {
    private const val PREFS_NAME = "nuvio_music_listening"
    private const val KEY_PAYLOAD = "payload"
    private const val EVENT_FILE = "music_listen_events.jsonl"
    private const val MAX_TRACKS = 1_000
    private const val MAX_ARTISTS = 400
    private const val MAX_TICK_MS = 5_000L
    private const val FLUSH_HEARD_MS = 15_000L

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private var prefs: SharedPreferences? = null
    private var filesDir: File? = null

    /** Whose these are, see [MusicAccountData]. */
    private var slot = MusicAccountData.PRIMARY_SLOT
    private var eventLog: MusicListenEventLog? = null
    private var tracks: List<MusicTrackListen> = emptyList()
    private var artists: List<MusicArtistListen> = emptyList()
    private var days: List<MusicDayListen> = emptyList()
    private var pendingHeardMs = 0L

    // What the account's other devices played, from the setup sync. Never saved here or sent back as this device's own.
    private var otherEvents: List<MusicListenEvent> = emptyList()
    private var otherTracks: Map<String, MusicTrackListen> = emptyMap()
    private var otherArtists: Map<String, MusicArtistListen> = emptyMap()
    private var otherDays: List<MusicDayListen> = emptyList()
    private var otherPlays = 0

    // Both together: what the stats and the recommendations read.
    private var everyTrack: List<MusicTrackListen> = emptyList()
    private var everyArtist: List<MusicArtistListen> = emptyList()
    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision.asStateFlow()

    private val _statsRevision = MutableStateFlow(0L)

    /**
     * Bumps on everything [revision] does and also whenever listening time is added, so a stats page
     * can redraw. Curation does not read this one: time ticks must not rebuild recommendations.
     */
    val statsRevision: StateFlow<Long> = _statsRevision.asStateFlow()

    var totalPlays: Int = 0
        private set
    var trackCount: Int = 0
        private set
    var artistCount: Int = 0
        private set

    @Synchronized
    fun init(context: Context) {
        if (prefs != null) return
        val store = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs = store
        // The play-by-play log lives in its own file and is read on a background thread.
        filesDir = context.applicationContext.filesDir
        MusicAccountData.init(context)
        slot = MusicAccountData.slot.value
        read(store)
    }

    /** Reads the saved history. */
    private fun read(store: SharedPreferences) {
        eventLog = filesDir?.let { dir ->
            MusicListenEventLog(File(dir, MusicAccountData.fileName(EVENT_FILE, slot))).also { it.warmUp() }
        }
        val payload = runCatching {
            store.getString(MusicAccountData.name(KEY_PAYLOAD, slot), null)
                ?.let { json.decodeFromString<MusicListeningPayload>(it) }
        }.getOrNull()
        tracks = payload?.tracks.orEmpty()
        artists = payload?.artists.orEmpty()
        days = payload?.days.orEmpty()
        forgetOthers()
        recalculateStats()
    }

    /** Goes on with [next]'s history; the one here stays saved. */
    @Synchronized
    fun useSlot(next: String) {
        val store = prefs ?: return
        if (next == slot) return
        flushHeardTime()
        eventLog?.flushNow()
        slot = next
        read(store)
        _revision.value++
        _statsRevision.value++
    }

    /** Records one real listen of [song]. Safe to call from the player's main thread. */
    @Synchronized
    fun record(song: Song) {
        val title = song.title.trim()
        if (song.videoId.isBlank() || title.isBlank()) return
        // Local files cannot seed a YouTube radio or be replayed from a personal row.
        if (!song.isYouTubeTrack()) return
        val now = System.currentTimeMillis()
        val leadArtist = MusicFilters.splitArtistNames(song.artist).firstOrNull() ?: song.artist
        val artist = MusicFilters.cleanArtistName(leadArtist).ifBlank { "Unknown Artist" }
        val artistKey = MusicFilters.normalizeArtistName(leadArtist)
        val artistId = song.artistId
            ?: song.artists.firstOrNull()?.browseId?.takeIf { it.isNotBlank() }

        val existingTrack = tracks.firstOrNull { it.videoId == song.videoId }
        val updatedTrack = MusicTrackListen(
            videoId = song.videoId,
            title = title,
            artist = artist,
            artistId = artistId ?: existingTrack?.artistId,
            isVideo = song.isVideo,
            plays = (existingTrack?.plays ?: 0) + 1,
            lastPlayedMs = now
        )
        tracks = (listOf(updatedTrack) + tracks.filterNot { it.videoId == song.videoId })
            .sortedWith(compareByDescending<MusicTrackListen> { it.plays }.thenByDescending { it.lastPlayedMs })
            .take(MAX_TRACKS)

        if (artistKey.isNotBlank()) {
            val existingArtist = artists.firstOrNull { it.normalized == artistKey }
            val updatedArtist = MusicArtistListen(
                normalized = artistKey,
                name = artist.ifBlank { existingArtist?.name ?: artistKey },
                artistId = artistId ?: existingArtist?.artistId,
                plays = (existingArtist?.plays ?: 0) + 1,
                lastPlayedMs = now
            )
            artists = (listOf(updatedArtist) + artists.filterNot { it.normalized == artistKey })
                .sortedWith(compareByDescending<MusicArtistListen> { it.plays }.thenByDescending { it.lastPlayedMs })
                .take(MAX_ARTISTS)
        }

        // Anything heard so far lands on the same day as this play, so fold it in first.
        val estimated = MusicListeningDays.estimateFor(song.durationMillis())
        days = MusicListeningDays.add(
            days = days,
            day = MusicListeningDays.localDayNumber(now),
            plays = 1,
            estimatedMs = estimated,
            heardMs = takePendingHeardMs()
        )
        // One line per counted play. Time heard on this song is credited to it as it keeps playing;
        // a play counted without any (the video player) is credited with the song's length.
        eventLog?.add(MusicListenEvent(now, song.videoId, artist, title, estimated), capMs = estimated)

        recalculateStats()
        persist()
        _revision.value++
        _statsRevision.value++
        MusicLibrarySync.playCounted()
    }

    /**
     * Adds [deltaMs] of time the listener actually spent playing, whether or not the song later counts
     * as a play. The player calls this on its listening tick. The time is held in memory and written in
     * batches of about 15 seconds, so calling it often is cheap; it never touches [revision].
     * [videoId], when known, is the song being heard: the time is then also credited to that song's
     * entry in the play-by-play log.
     */
    @Synchronized
    fun recordListenedTime(deltaMs: Long, videoId: String? = null) {
        if (deltaMs <= 0L || prefs == null) return
        val tick = deltaMs.coerceAtMost(MAX_TICK_MS)
        pendingHeardMs += tick
        if (videoId != null) eventLog?.noteHeard(videoId, tick)
        if (pendingHeardMs >= FLUSH_HEARD_MS) flushHeardTime()
    }

    /** The per-day history, oldest first, with time still waiting in memory included. */
    @Synchronized
    fun dayHistory(): List<MusicDayListen> {
        flushHeardTime()
        if (otherDays.isEmpty()) return days
        return (days + otherDays).groupBy { it.day }.toSortedMap().map { (day, parts) ->
            MusicDayListen(
                day = day,
                plays = parts.sumOf { it.plays },
                estimatedMs = parts.sumOf { it.estimatedMs },
                // once one device measured the day, the other's part has to be in the measured time too
                heardMs = if (parts.none { it.heardMs > 0L }) 0L else parts.sumOf { MusicListeningDays.effectiveMs(it) }
            )
        }
    }

    /** The play-by-play log, oldest first: one entry per counted play, newest 50,000 kept. */
    fun listenEvents(): List<MusicListenEvent> {
        val (log, others) = synchronized(this) { eventLog to otherEvents }
        val own = log?.snapshot().orEmpty()
        return if (others.isEmpty()) own else (own + others).sortedBy { it.timeMs }
    }

    // ---------- Sync (MusicLibrarySync) ----------

    /** The plays counted on this device only. */
    internal fun ownEvents(): List<MusicListenEvent> = synchronized(this) { eventLog }?.snapshot().orEmpty()

    @Synchronized
    internal fun ownDays(): List<MusicDayListen> {
        flushHeardTime()
        return days
    }

    /** Plays counted here before days were kept. */
    @Synchronized
    internal fun ownEarlierPlays(): Int = (tracks.sumOf { it.plays } - days.sumOf { it.plays }).coerceAtLeast(0)

    /**
     * Shows what the account's other devices played together with this one's. [everyPlay] may hold this device's own
     * plays too: they are left out here, so none counts twice. [days] and [earlier] are the others' only.
     */
    internal fun setOthers(expected: String, everyPlay: List<MusicListenEvent>, days: List<MusicDayListen>, earlier: Int) {
        val own = ownEvents().mapTo(HashSet()) { it.timeMs to it.videoId }
        val events = everyPlay.filter { (it.timeMs to it.videoId) !in own }
        synchronized(this) {
            if (slot != expected) return
            val plays = days.sumOf { it.plays } + earlier
            if (events == otherEvents && days == otherDays && plays == otherPlays) return
            otherEvents = events
            otherDays = days
            otherPlays = plays
            otherTracks = events.groupBy { it.videoId }.mapValues { (id, list) ->
                list.last().let { MusicTrackListen(id, it.title, it.artist, plays = list.size, lastPlayedMs = it.timeMs) }
            }
            otherArtists = events.groupBy { MusicFilters.normalizeArtistName(it.artist) }.filterKeys { it.isNotBlank() }
                .mapValues { (key, list) -> list.last().let { MusicArtistListen(key, it.artist, plays = list.size, lastPlayedMs = it.timeMs) } }
            recalculateStats()
            _revision.value++
            _statsRevision.value++
        }
    }

    private fun forgetOthers() {
        otherEvents = emptyList()
        otherTracks = emptyMap()
        otherArtists = emptyMap()
        otherDays = emptyList()
        otherPlays = 0
    }

    /** Every artist kept, most played first. */
    @Synchronized
    fun allArtists(): List<MusicArtistListen> = everyArtist

    /** Every track kept, most played first. */
    @Synchronized
    fun allTracks(): List<MusicTrackListen> = everyTrack

    private fun takePendingHeardMs(): Long = pendingHeardMs.also { pendingHeardMs = 0L }

    private fun flushHeardTime() {
        val heard = takePendingHeardMs()
        if (heard <= 0L) return
        days = MusicListeningDays.add(
            days = days,
            day = MusicListeningDays.localDayNumber(System.currentTimeMillis()),
            plays = 0,
            estimatedMs = 0L,
            heardMs = heard
        )
        persist()
        _statsRevision.value++
    }

    fun heardIds(): Set<String> = synchronized(this) {
        everyTrack.mapTo(HashSet()) { it.videoId }
    }

    fun topTracks(limit: Int = 8): List<MusicTrackListen> = synchronized(this) {
        everyTrack.take(limit)
    }

    /**
     * Songs you played several times and have not touched for a week or more, most played first.
     * Only catalogue tracks: a server file has no cover to show.
     */
    fun timeCapsule(limit: Int = 30): List<MusicTrackListen> = synchronized(this) {
        val cutoff = System.currentTimeMillis() - 7L * 24 * 60 * 60 * 1000
        everyTrack
            .filter { it.plays >= 2 && it.lastPlayedMs in 1..cutoff && ':' !in it.videoId }
            .sortedByDescending { it.plays }
            .take(limit)
    }

    /** Counted plays of every artist heard after [sinceMs], by normalized name. */
    fun artistPlaysSince(sinceMs: Long): Map<String, Int> = synchronized(this) {
        everyArtist.filter { it.lastPlayedMs >= sinceMs }.associate { it.normalized to it.plays }
    }

    fun topArtists(limit: Int = 6): List<MusicArtistListen> = synchronized(this) {
        everyArtist.take(limit)
    }

    /** Tracks ordered by when they were last heard, newest first. */
    fun recentlyPlayed(limit: Int = 20): List<MusicTrackListen> = synchronized(this) {
        everyTrack.sortedByDescending { it.lastPlayedMs }.take(limit)
    }

    fun clear() = synchronized(this) {
        tracks = emptyList()
        artists = emptyList()
        days = emptyList()
        forgetOthers()
        pendingHeardMs = 0L
        eventLog?.clear()
        recalculateStats()
        prefs?.edit()?.remove(MusicAccountData.name(KEY_PAYLOAD, slot))?.apply()
        _revision.value++
        _statsRevision.value++
    }

    private fun recalculateStats() {
        everyTrack = if (otherTracks.isEmpty()) tracks else {
            val own = tracks.mapTo(HashSet()) { it.videoId }
            (tracks.map { t -> otherTracks[t.videoId]?.let { t.copy(plays = t.plays + it.plays, lastPlayedMs = maxOf(t.lastPlayedMs, it.lastPlayedMs)) } ?: t } +
                otherTracks.values.filter { it.videoId !in own })
                .sortedWith(compareByDescending<MusicTrackListen> { it.plays }.thenByDescending { it.lastPlayedMs })
        }
        everyArtist = if (otherArtists.isEmpty()) artists else {
            val own = artists.mapTo(HashSet()) { it.normalized }
            (artists.map { a -> otherArtists[a.normalized]?.let { a.copy(plays = a.plays + it.plays, lastPlayedMs = maxOf(a.lastPlayedMs, it.lastPlayedMs)) } ?: a } +
                otherArtists.values.filter { it.normalized !in own })
                .sortedWith(compareByDescending<MusicArtistListen> { it.plays }.thenByDescending { it.lastPlayedMs })
        }
        totalPlays = tracks.sumOf { it.plays } + otherPlays
        trackCount = everyTrack.size
        artistCount = everyArtist.size
    }

    private fun persist() {
        val store = prefs ?: return
        runCatching {
            store.edit()
                .putString(MusicAccountData.name(KEY_PAYLOAD, slot), json.encodeToString(MusicListeningPayload(tracks, artists, days)))
                .apply()
        }
    }
}
