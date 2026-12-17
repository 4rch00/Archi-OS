package com.nuvio.app.music

import com.nuvio.app.youtube.YouTubeAccountState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** YouTube sign-in is not wired on iOS yet; the account panel reports signed out. */
actual object MusicYouTubeAccount {
    private val _state = MutableStateFlow(YouTubeAccountState(checked = true))
    actual val state: StateFlow<YouTubeAccountState> = _state.asStateFlow()

    actual fun refresh() = Unit

    actual fun startSignIn() {
        _state.update { it.copy(error = "YouTube sign-in isn't available on this device yet.") }
    }

    actual fun cancelSignIn() {
        _state.update { it.copy(error = null, code = null) }
    }

    actual fun linkToNuvioOne() = Unit

    actual fun selectAccount(id: Int, onDone: () -> Unit) = onDone()

    actual fun signOut(onDone: () -> Unit) = onDone()
}
