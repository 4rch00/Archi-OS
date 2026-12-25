package com.nuvio.tv.music

import android.content.Context
import android.content.SharedPreferences
import com.music.bitchord.data.model.Song
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** What a track's listen amounted to when playback left it. */
internal enum class MusicTrackLeave { IGNORED, SKIPPED, PLAYED }

/** One song dropped early. [artistKeys] are the normalized names of every credited artist. */
@Serializable
internal data class MusicSkipEvent(
    val videoId: String,
    val artistKeys: List<String>,
    val atMs: Long
)

/** A song the listener asked never to see on a curated shelf again. */
@Serializable
internal data class MusicDontRecommendSong(
    val videoId: String,
    val title: String,
    val artist: String
)

/** An artist the listener asked never to see on a curated shelf again. [key] is the normalized name. */
@Serializable
internal data class MusicDontRecommendArtist(
    val key: String,
    val name: String
)

@Serializable
private data class MusicTasteSignalsPayload(
    val skips: List<MusicSkipEvent> = emptyList(),
    val songs: List<MusicDontRecommendSong> = emptyList(),
    val artists: List<MusicDontRecommendArtist> = emptyList()
)

/**
 * The songs and artists a curated shelf must keep out, read once per build.
 * An empty instance blocks nothing.
 */
internal class MusicBlockedTaste(
    val songIds: Set<String> = emptySet(),
    val artistKeys: Set<String> = emptySet(),
    /** Songs given a thumbs-down, by [MusicSettings.songKey], so every version of one stays out. */
    val dislikedKeys: Set<String> = emptySet(),
    /** Changes only with the listener's own don't-recommend picks, not with skips. */
    val chosen: Int = 0
) {
    fun blocks(song: Song): Boolean =
        song.videoId in songIds ||
            song.isDisliked(dislikedKeys) ||
            MusicTasteSignals.creditedArtistKeys(song).any { it in artistKeys }

    /** Changes whenever the blocklist changes, so a cached curation built before it is stale. */
    val fingerprint: String
        get() = if (songIds.isEmpty() && artistKeys.isEmpty() && dislikedKeys.isEmpty()) {
            "none"
        } else {
            "${songIds.sorted().joinToString(",").hashCode()}.${artistKeys.sorted().joinToString(",").hashCode()}.${dislikedKeys.sorted().hashCode()}"
        }

    companion object {
        val NONE = MusicBlockedTaste()
    }
}

/**
 * Negative taste signals for the Music curator: songs dropped in the first seconds
 * (skip memory) and the listener's own "don't recommend again" picks.
 *
 * The skip rule is taken from the Mochy Music listening signals: a track counts as
 * skipped when it was heard for under 30 seconds and under half its length, and
 * tracks shorter than 40 seconds or heard for under 300 ms say nothing. A skipped
 * song, and an artist skipped [ARTIST_SKIP_LIMIT] times, stay off every curated
 * shelf for [AVOID_DAYS] days. Don't-recommend picks stay until the listener removes them.
 *
 * Adapted from Mochy Music (https://github.com/realidkroo/Mochy-Music), GPL-3.0.
 *
 * Like [MusicListeningStore], this stays on the device. Songs given a thumbs-down count as blocked too.
 */
internal object MusicTasteSignals {
    const val AVOID_DAYS = 14
    const val ARTIST_SKIP_LIMIT = 3
    private const val MIN_HEARD_MS = 300L
    private const val MIN_TRACK_MS = 40_000L
    private const val SKIP_WINDOW_MS = 30_000L
    private const val MAX_SKIPS = 200
    private const val DAY_MS = 86_400_000L
    private const val PREFS_NAME = "nuvio_music_taste_signals"
    private const val KEY_PAYLOAD = "payload"

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private var prefs: SharedPreferences? = null

    /** Whose these are, see [MusicAccountData]. */
    private var slot = MusicAccountData.PRIMARY_SLOT
    private var skips: List<MusicSkipEvent> = emptyList()
    private var songs: List<MusicDontRecommendSong> = emptyList()
    private var artists: List<MusicDontRecommendArtist> = emptyList()
    private val _revision = MutableStateFlow(0L)

    /** Bumps whenever the don't-recommend lists change, so a screen can redraw its list. */
    val revision: StateFlow<Long> = _revision.asStateFlow()

    @Synchronized
    fun init(context: Context) {
        if (prefs != null) return
        val store = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs = store
        MusicAccountData.init(context)
        slot = MusicAccountData.slot.value
        read(store)
    }

    private fun read(store: SharedPreferences) {
        val payload = runCatching {
            store.getString(MusicAccountData.name(KEY_PAYLOAD, slot), null)
                ?.let { json.decodeFromString<MusicTasteSignalsPayload>(it) }
        }.getOrNull()
        skips = payload?.skips.orEmpty().takeLast(MAX_SKIPS)
        songs = payload?.songs.orEmpty()
        artists = payload?.artists.orEmpty()
    }

    /** Goes on with [next]'s signals; the ones here stay saved. */
    @Synchronized
    fun useSlot(next: String) {
        val store = prefs ?: return
        if (next == slot) return
        slot = next
        read(store)
        _revision.value++
    }

    /**
     * Judges one finished listen. Call it when the player moves off [song]:
     * [listenedMs] is the time actually heard, [durationMs] the track length, or 0 when unknown.
     */
    @Synchronized
    fun onTrackLeft(song: Song, listenedMs: Long, durationMs: Long) {
        if (song.videoId.isBlank()) return
        if (classifyTrackLeave(listenedMs, durationMs) != MusicTrackLeave.SKIPPED) return
        val event = MusicSkipEvent(
            videoId = song.videoId,
            artistKeys = creditedArtistKeys(song),
            atMs = System.currentTimeMillis()
        )
        skips = (skips + event).takeLast(MAX_SKIPS)
        persist()
    }

    /** The blocklist in force at [now]: recent skips plus the listener's own picks. */
    @Synchronized
    fun blocked(now: Long = System.currentTimeMillis()): MusicBlockedTaste {
        val since = now - AVOID_DAYS * DAY_MS
        val window = skips.filter { it.atMs >= since }
        return MusicBlockedTaste(
            songIds = avoidedSongIds(window) + songs.mapTo(HashSet()) { it.videoId },
            artistKeys = avoidedArtistKeys(window, ARTIST_SKIP_LIMIT, MusicListeningStore.artistPlaysSince(since)) +
                artists.mapTo(HashSet()) { it.key },
            dislikedKeys = MusicSettings.disliked.value,
            chosen = (songs.map { it.videoId } + artists.map { it.key } + MusicSettings.disliked.value).sorted().hashCode()
        )
    }

    /** How many songs were skipped after [sinceMs]. */
    @Synchronized
    fun skipsSince(sinceMs: Long): Int = skips.count { it.atMs > sinceMs }

    /** Adds a song to the never-recommend list. Returns false when it was already there or has no id. */
    @Synchronized
    fun addDontRecommendSong(song: Song): Boolean {
        if (song.videoId.isBlank() || songs.any { it.videoId == song.videoId }) return false
        songs = songs + MusicDontRecommendSong(
            videoId = song.videoId,
            title = song.title.trim(),
            artist = song.artist.trim()
        )
        commit()
        return true
    }

    @Synchronized
    fun removeDontRecommendSong(videoId: String) {
        if (songs.none { it.videoId == videoId }) return
        songs = songs.filterNot { it.videoId == videoId }
        commit()
    }

    /** Adds an artist by name. Returns false when the name is blank or already listed. */
    @Synchronized
    fun addDontRecommendArtist(name: String): Boolean {
        val key = MusicFilters.normalizeArtistName(name)
        if (key.isBlank() || artists.any { it.key == key }) return false
        artists = artists + MusicDontRecommendArtist(
            key = key,
            name = MusicFilters.cleanArtistName(name).ifBlank { name.trim() }
        )
        commit()
        return true
    }

    @Synchronized
    fun removeDontRecommendArtist(name: String) {
        val key = MusicFilters.normalizeArtistName(name)
        if (artists.none { it.key == key }) return
        artists = artists.filterNot { it.key == key }
        commit()
    }

    @Synchronized
    fun dontRecommendSongs(): List<MusicDontRecommendSong> = songs

    @Synchronized
    fun dontRecommendArtists(): List<MusicDontRecommendArtist> = artists

    /** Writes the synced lists while they are still [expected]'s. */
    @Synchronized
    internal fun replaceDontRecommend(expected: String, songs: List<MusicDontRecommendSong>, artists: List<MusicDontRecommendArtist>) {
        if (slot != expected || (songs == this.songs && artists == this.artists)) return
        this.songs = songs
        this.artists = artists
        commit()
    }

    /** Clears skip memory and both don't-recommend lists. */
    @Synchronized
    fun clear() {
        skips = emptyList()
        songs = emptyList()
        artists = emptyList()
        prefs?.edit()?.remove(MusicAccountData.name(KEY_PAYLOAD, slot))?.apply()
        _revision.value++
    }

    private fun commit() {
        persist()
        _revision.value++
    }

    private fun persist() {
        val store = prefs ?: return
        runCatching {
            store.edit()
                .putString(MusicAccountData.name(KEY_PAYLOAD, slot), json.encodeToString(MusicTasteSignalsPayload(skips, songs, artists)))
                .apply()
        }
    }

    /** Normalized keys of every artist credited on [song], lead first. */
    internal fun creditedArtistKeys(song: Song): List<String> =
        (MusicFilters.splitArtistNames(song.artist) + song.artists.map { it.name })
            .map { MusicFilters.normalizeArtistName(it) }
            .filter { it.isNotBlank() }
            .distinct()

    /** Mochy's rule: below 300 ms, or a jingle under 40 s, says nothing; under 30 s and under half the track is a skip. */
    internal fun classifyTrackLeave(listenedMs: Long, durationMs: Long): MusicTrackLeave = when {
        listenedMs < MIN_HEARD_MS -> MusicTrackLeave.IGNORED
        durationMs in 1 until MIN_TRACK_MS -> MusicTrackLeave.IGNORED
        listenedMs < SKIP_WINDOW_MS && (durationMs <= 0L || listenedMs < durationMs / 2) -> MusicTrackLeave.SKIPPED
        else -> MusicTrackLeave.PLAYED
    }

    /** Song ids skipped inside the window. */
    internal fun avoidedSongIds(events: List<MusicSkipEvent>): Set<String> =
        events.mapTo(HashSet()) { it.videoId }

    /**
     * Artist keys skipped at least [limit] times inside the window; each credited artist counts per skip. An artist
     * played at least as often as skipped ([plays]) stays: passing over a few songs of a favourite is not a dislike.
     */
    internal fun avoidedArtistKeys(
        events: List<MusicSkipEvent>,
        limit: Int,
        plays: Map<String, Int> = emptyMap()
    ): Set<String> =
        events.asSequence()
            .flatMap { it.artistKeys.asSequence() }
            .groupingBy { it }
            .eachCount()
            .filter { (key, count) -> count >= limit && count > (plays[key] ?: 0) }
            .keys
}
