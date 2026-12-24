package com.nuvio.app.music

import com.nuvio.app.music.engine.data.model.Song
import kotlin.math.abs

/**
 * What the Mix It editor and planner learn about a song's tempo, read from the analysis crossmix keeps
 * (beats, bar lines, the silence at the start). The analysis is not run here; this only presents it.
 */
internal class MusicCrossmixMixItTiming(private val analysis: MusicCrossmixTrackAnalysis) : MusicMixItTrackTiming {
    override val bpm: Double? get() = analysis.bpm?.toDouble()
    override val isBeatReliable: Boolean get() = analysis.isBeatReliable
    override val leadingSilenceEndMs: Long get() = analysis.leadingSilenceEndMs

    /** The beat nearest [ms] and the steady period around it, so a snap lands on the song's own beats. */
    override fun gridAt(ms: Long): MusicMixItBeatGrid? {
        if (!analysis.isBeatReliable) return null
        val period = analysis.localBeatMs(ms) ?: return null
        val beats = analysis.beatsMs
        val nearest = beats.indices.minByOrNull { abs(beats[it] - ms) } ?: return null
        return MusicMixItBeatGrid(firstBeatMs = beats[nearest].toDouble(), periodMs = period)
    }
}

/**
 * The Mix It editor's view of the player: the song that is playing, the queue around it, where the
 * playhead is and the tempo data crossmix has read. Asking for the timing of a song that is not read
 * yet starts reading it and answers null; ask again a moment later.
 */
internal class MusicMixItHostImpl : MusicMixItHost {
    override fun currentSong(): Song? {
        val state = MusicPlayer.state.value
        return state.queue.getOrNull(state.index) ?: state.song
    }

    override fun queue(): List<Song> = MusicPlayer.state.value.queue

    override fun currentIndex(): Int = MusicPlayer.state.value.index

    override fun positionMs(): Long = MusicPlayer.livePositionMs()

    override fun timingFor(song: Song): MusicMixItTrackTiming? =
        MusicPlayer.mixItAnalysisFor(song)?.let(::MusicCrossmixMixItTiming)

    override fun enqueue(songs: List<Song>) {
        songs.forEach { MusicPlayer.enqueue(it) }
    }

    override fun replaceQueue(songs: List<Song>, startIndex: Int) {
        MusicPlayer.playQueue(songs, startIndex)
    }
}
