package com.nuvio.app.music

import com.nuvio.app.music.engine.data.model.Song
import com.nuvio.app.music.engine.data.sources.TrackMatcher
import kotlin.math.abs

/**
 * Whether two entries are one song listed twice: by two sources, or once with its guest in the title and once without.
 * A remix, a live take or a cut of a very different length is a song of its own.
 */
internal fun sameRecording(left: Song, right: Song): Boolean {
    if (left.videoId == right.videoId) return true
    val a = TrackMatcher.parseTitle(left.title, left.artist)
    val b = TrackMatcher.parseTitle(right.title, right.artist)
    if (a.core.isEmpty() || a.core != b.core || a.versions != b.versions) return false
    if (!TrackMatcher.sharesArtist(left.artist, right.artist)) return false
    val first = TrackMatcher.secondsOf(left.durationText) ?: return true
    val second = TrackMatcher.secondsOf(right.durationText) ?: return true
    return abs(first - second) <= maxOf(first, second) * 0.3
}

/** These songs with each one only once: the copy that comes first, or [keep] for the song it is a copy of. */
internal fun List<Song>.withoutRepeats(keep: Song? = null): List<Song> {
    val out = ArrayList<Song>(size)
    for (song in this) {
        if (keep != null && song.videoId != keep.videoId && sameRecording(song, keep)) continue
        if (out.none { sameRecording(it, song) }) out += song
    }
    return out
}
