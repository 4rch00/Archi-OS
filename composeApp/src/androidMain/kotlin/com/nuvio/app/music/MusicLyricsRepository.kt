package com.nuvio.app.music

import com.nuvio.app.music.engine.data.lyrics.BetterLyrics
import com.nuvio.app.music.engine.data.lyrics.BiniLyrics
import com.nuvio.app.music.engine.data.lyrics.LrcLib
import com.nuvio.app.music.engine.data.lyrics.LyricLine
import com.nuvio.app.music.engine.data.lyrics.YouTubeMusicLyrics
import com.nuvio.app.music.engine.data.lyrics.YouTubeTranscriptLyrics
import com.nuvio.app.music.engine.data.lyrics.artistForLyricsSearch
import com.nuvio.app.music.engine.data.lyrics.forLyricsSearch
import com.nuvio.app.music.engine.data.model.Song
import com.nuvio.app.music.engine.data.model.durationMillis
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

/**
 * Lyrics for a track, trying BitChord's word-synced providers first and falling back to
 * line-synced LRCLIB and YouTube.
 *
 * BiniLyrics and BetterLyrics return Apple Music TTML with per-word timing; LRCLIB is
 * line-synced; YouTube Music's Lyrics tab and transcript are the last resort for tracks the
 * catalogues don't have. All providers are asked concurrently, but answers are taken in that
 * priority order.
 */
object MusicLyricsRepository {
    data class Lyrics(
        val source: String,
        val lines: List<LyricLine>
    ) {
        val hasTiming: Boolean get() = lines.any { it.timeMs > 0L }
        val wordSynced: Boolean get() = lines.any { it.isWordSynced }
    }

    private const val PROVIDER_TIMEOUT_MS = 5_000L
    private const val YOUTUBE_TIMEOUT_MS = 4_000L

    private val cache = ConcurrentHashMap<String, Lyrics>()

    fun cached(videoId: String): Lyrics? = cache[videoId]

    /** Drops what is remembered for [videoId], so the next look finds the lyrics again (after its own timing changed). */
    fun forget(videoId: String) {
        cache.remove(videoId)
    }

    suspend fun lyrics(song: Song): Lyrics? {
        cache[song.videoId]?.let { return it }
        // lyrics the listener tapped out for this song beat every provider: they made them for this recording
        MusicLyricsTapStore.get(song.videoId)?.let { lines ->
            return Lyrics("Synced by you", lines).also { cache[song.videoId] = it }
        }
        val title = song.title.forLyricsSearch()
        val artist = song.artist.withoutChannelHandles().artistForLyricsSearch()
        val durationMs = song.durationMillis()
        val album = song.albumName

        return coroutineScope {
            val bini = async {
                withTimeoutOrNull(PROVIDER_TIMEOUT_MS) {
                    runCatching { BiniLyrics.lyrics(title, artist, durationMs, album) }.getOrNull()?.lines
                }
            }
            val better = async {
                withTimeoutOrNull(PROVIDER_TIMEOUT_MS) {
                    runCatching { BetterLyrics.lyrics(title, artist, durationMs, album) }.getOrNull()
                }
            }
            val lrcLib = async {
                withTimeoutOrNull(PROVIDER_TIMEOUT_MS) {
                    runCatching { LrcLib.lyrics(title, artist, durationMs) }.getOrNull()
                }
            }
            val youtubeMusic = async {
                withTimeoutOrNull(YOUTUBE_TIMEOUT_MS) {
                    runCatching { YouTubeMusicLyrics.lyrics(song.videoId) }.getOrNull()
                }
            }
            val youtubeTranscript = async {
                withTimeoutOrNull(YOUTUBE_TIMEOUT_MS) {
                    runCatching { YouTubeTranscriptLyrics.lyrics(song.videoId) }.getOrNull()
                }
            }

            fun found(lines: List<LyricLine>?, source: String): Lyrics? {
                val usable = lines?.takeIf { list ->
                    list.any { it.text.isNotBlank() }
                } ?: return null
                return Lyrics(source, usable).also { cache[song.videoId] = it }
            }

            val biniLines = bini.await()
            if (biniLines?.any { it.isWordSynced } == true) {
                return@coroutineScope found(biniLines, "Apple Music · BiniLyrics")
            }
            val betterLines = better.await()
            if (betterLines?.any { it.isWordSynced } == true) {
                return@coroutineScope found(betterLines, "BetterLyrics")
            }
            found(biniLines, "Apple Music · BiniLyrics")?.let { return@coroutineScope it }
            found(betterLines, "BetterLyrics")?.let { return@coroutineScope it }
            found(lrcLib.await(), "LRCLIB")?.let { return@coroutineScope it }
            found(youtubeTranscript.await(), "Captions")?.let { return@coroutineScope it }
            found(youtubeMusic.await(), "Music catalogue")?.let { return@coroutineScope it }
            // lyrics modules the listener added, in their module order, only once nothing above had the song
            MusicModuleSources.lyrics(song)?.let { (name, lines) -> found(lines, name) }
        }
    }
}
