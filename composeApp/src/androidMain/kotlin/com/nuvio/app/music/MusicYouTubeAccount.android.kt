package com.nuvio.app.music

import com.nuvio.app.youtube.YouTubeAccountState
import com.nuvio.app.youtube.YouTubeAccountViewModel
import kotlinx.coroutines.flow.StateFlow

actual object MusicYouTubeAccount {
    private val viewModel: YouTubeAccountViewModel by lazy {
        YouTubeAccountViewModel(
            checkNotNull(MusicPrefs.applicationContext()) { "MusicPrefs.initialize() has not been called" }
        )
    }

    actual val state: StateFlow<YouTubeAccountState> get() = viewModel.state

    actual fun refresh() = viewModel.refresh()

    actual fun startSignIn() = viewModel.startSignIn()

    actual fun cancelSignIn() = viewModel.cancelSignIn()

    actual fun linkToNuvioOne() = viewModel.linkToNuvioOne()

    actual fun selectAccount(id: Int, onDone: () -> Unit) = viewModel.selectAccount(id, onDone)

    actual fun signOut(onDone: () -> Unit) = viewModel.signOut(onDone)
}
