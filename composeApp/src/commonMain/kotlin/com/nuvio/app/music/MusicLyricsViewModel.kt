package com.nuvio.app.music

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.app.music.engine.data.model.Song
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class MusicLyricsViewModel : ViewModel() {
    sealed interface State {
        data object Idle : State
        data object Loading : State
        data class Ready(val lyrics: MusicLyricsRepository.Lyrics) : State
        data class Unavailable(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    private var loadJob: Job? = null
    private var loadedVideoId: String? = null

    fun load(song: Song?) {
        if (song == null) {
            loadJob?.cancel()
            loadedVideoId = null
            _state.value = State.Idle
            return
        }
        // The lyric providers carry no explicit flag of their own, so the song's catalogue flag
        // is what decides. An unknown flag counts as explicit here for the same reason it does in
        // the queue: showing a child's song's words because a badge was missing is the worse miss.
        if (MusicSettings.filterExplicitLyrics.value && song.isExplicit != false) {
            loadJob?.cancel()
            loadedVideoId = song.videoId
            _state.value = State.Unavailable(HIDDEN)
            return
        }
        if (song.videoId == loadedVideoId && _state.value is State.Ready) return
        loadedVideoId = song.videoId
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _state.value = State.Loading
            val result = runCatching { MusicLyricsRepository.lyrics(song) }.getOrNull()
            _state.value = if (result != null) {
                State.Ready(result)
            } else {
                State.Unavailable("No lyrics found for this track.")
            }
        }
    }

    companion object {
        /** Shown instead of words that the filter is keeping back. */
        const val HIDDEN = "Lyrics are hidden for explicit songs."
    }
}
