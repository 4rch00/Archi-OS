package com.nuvio.app.music

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nuvio.app.music.engine.data.lyrics.LyricLine
import com.nuvio.app.music.engine.data.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MusicLyricsViewModel : ViewModel() {
    sealed interface State {
        data object Idle : State
        data object Loading : State
        data class Ready(val lyrics: MusicLyricsRepository.Lyrics) : State
        data class Unavailable(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    // Extra per-line text, parallel to the lyric lines of the current song: index i belongs to
    // the i-th line. Empty when there is nothing to show; null where a line has no reading or no
    // translation (blank lines, gaps, or a line the service left alone).
    private val _readings = MutableStateFlow<List<String?>>(emptyList())
    internal val readings: StateFlow<List<String?>> = _readings.asStateFlow()

    private val _translations = MutableStateFlow<List<String?>>(emptyList())
    internal val translations: StateFlow<List<String?>> = _translations.asStateFlow()

    private val _translationStatus = MutableStateFlow<LyricsTranslationStatus>(LyricsTranslationStatus.Idle)
    internal val translationStatus: StateFlow<LyricsTranslationStatus> = _translationStatus.asStateFlow()

    // Whether translation is on for this session. It is not saved: the next launch starts with it off.
    private val _translationOn = MutableStateFlow(false)
    internal val translationOn: StateFlow<Boolean> = _translationOn.asStateFlow()

    internal val settings: StateFlow<LyricsTranslationSettings> = MusicLyricsTranslationSettings.state

    private var loadJob: Job? = null
    private var loadedVideoId: String? = null

    private var lyricSongId: String? = null
    private var lyricLines: List<LyricLine> = emptyList()
    private var readingJob: Job? = null
    private var translationJob: Job? = null

    init {
        // A change to reading on/off or the script re-reads the lines at once.
        viewModelScope.launch {
            MusicLyricsTranslationSettings.state
                .map { it.readingsEnabled to it.readingStyle }
                .distinctUntilChanged()
                .drop(1)
                .collect { refreshReadings() }
        }
        // A change to service, language, mode, model, address or instructions translates again when translation is on.
        viewModelScope.launch {
            MusicLyricsTranslationSettings.state
                .map { it.translationSignature() }
                .distinctUntilChanged()
                .drop(1)
                .collect { if (_translationOn.value) translateCurrent() }
        }
    }

    /**
     * Gives the view model a context for the saved settings, the keys and the translation cache.
     * The lyrics screen calls this once when it opens. Without it, readings still work with the
     * defaults and translation falls back to Google with nothing kept on disk.
     */
    fun attachContext(context: Context) {
        MusicLyricsTranslationSettings.init(context.applicationContext)
        refreshReadings()
        if (_translationOn.value) translateCurrent()
    }

    /** Looks the lyrics up again, for after the song's own timing was saved or removed. */
    fun reload(song: Song?) {
        loadedVideoId = null
        load(song)
    }

    fun load(song: Song?) {
        if (song == null) {
            loadJob?.cancel()
            loadedVideoId = null
            _state.value = State.Idle
            setLyricLines(null, emptyList())
            return
        }
        // The lyric providers carry no explicit flag of their own, so the song's catalogue flag
        // is what decides. An unknown flag counts as explicit here for the same reason it does in
        // the queue: showing a child's song's words because a badge was missing is the worse miss.
        if (MusicSettings.filterExplicitLyrics.value && song.isExplicit != false) {
            loadJob?.cancel()
            loadedVideoId = song.videoId
            _state.value = State.Unavailable(HIDDEN)
            setLyricLines(null, emptyList())
            return
        }
        if (song.videoId == loadedVideoId && _state.value is State.Ready) return
        loadedVideoId = song.videoId
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _state.value = State.Loading
            setLyricLines(null, emptyList())
            val result = runCatching { MusicLyricsRepository.lyrics(song) }.getOrNull()
            _state.value = if (result != null) {
                State.Ready(result)
            } else {
                State.Unavailable("No lyrics found for this track.")
            }
            setLyricLines(if (result != null) song.videoId else null, result?.lines.orEmpty())
        }
    }

    /** Turns translation on (translating the current lyrics) or off (clearing them). */
    internal fun setTranslationOn(on: Boolean) {
        _translationOn.value = on
        if (on) {
            translateCurrent()
        } else {
            translationJob?.cancel()
            _translations.value = emptyList()
            _translationStatus.value = LyricsTranslationStatus.Idle
        }
    }

    /** Translates the current lyrics again, for after a failure or a change to the key. */
    internal fun retryTranslation() {
        if (_translationOn.value) translateCurrent() else setTranslationOn(true)
    }

    internal fun setReadingsEnabled(enabled: Boolean) {
        MusicLyricsTranslationSettings.update { it.copy(readingsEnabled = enabled) }
    }

    internal fun setReadingStyle(style: ReadingStyle) {
        MusicLyricsTranslationSettings.update { it.copy(readingStyle = style) }
    }

    private fun setLyricLines(songId: String?, lines: List<LyricLine>) {
        lyricSongId = songId
        lyricLines = lines
        translationJob?.cancel()
        _translations.value = emptyList()
        _translationStatus.value = LyricsTranslationStatus.Idle
        refreshReadings()
        if (_translationOn.value) translateCurrent()
    }

    private fun refreshReadings() {
        readingJob?.cancel()
        val lines = lyricLines
        val settings = MusicLyricsTranslationSettings.state.value
        if (!settings.readingsEnabled || lines.isEmpty()) {
            _readings.value = emptyList()
            return
        }
        val texts = lines.map { if (it.isGap) "" else it.text }
        readingJob = viewModelScope.launch {
            val readings = withContext(Dispatchers.Default) {
                MusicLyricsRomanizer.readings(texts, settings.readingStyle)
            }
            // a song change while the readings were being worked out must not put the old ones on the new lyrics
            if (lyricLines === lines) _readings.value = readings
        }
    }

    private fun translateCurrent() {
        translationJob?.cancel()
        val songId = lyricSongId
        val lines = lyricLines
        val indices = lines.indices.filter { lines[it].text.isNotBlank() }
        if (songId == null || indices.isEmpty()) {
            _translations.value = emptyList()
            _translationStatus.value = LyricsTranslationStatus.Idle
            return
        }
        val texts = indices.map { lines[it].text }
        val request = MusicLyricsTranslationSettings.currentRequest()
        _translationStatus.value = LyricsTranslationStatus.Translating
        translationJob = viewModelScope.launch {
            when (val outcome = MusicLyricsTranslator.translate(songId, texts, request)) {
                is LyricsTranslationOutcome.Translated -> {
                    val out = arrayOfNulls<String>(lines.size)
                    indices.forEachIndexed { k, index ->
                        // a line the service left in its own language is not shown twice
                        out[index] = outcome.lines.getOrNull(k)?.trim()?.takeIf {
                            it.isNotBlank() && !it.equals(texts[k].trim(), ignoreCase = true)
                        }
                    }
                    _translations.value = out.toList()
                    _translationStatus.value = LyricsTranslationStatus.Done
                }
                is LyricsTranslationOutcome.Failed -> {
                    _translations.value = emptyList()
                    _translationStatus.value = LyricsTranslationStatus.Failed(outcome.error)
                }
            }
        }
    }

    override fun onCleared() {
        readingJob?.cancel()
        translationJob?.cancel()
        super.onCleared()
    }

    companion object {
        /** Shown instead of words that the filter is keeping back. */
        const val HIDDEN = "Lyrics are hidden for explicit songs."
    }
}
