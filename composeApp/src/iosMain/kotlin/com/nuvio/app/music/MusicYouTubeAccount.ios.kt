package com.nuvio.app.music

import com.nuvio.app.youtube.YouTubeAccountState
import com.nuvio.app.youtube.account.YouTubeAccountManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * iOS Music window onto the shared TV device-code YouTube account engine.
 *
 * Mirrors Android's `YouTubeAccountViewModel` backed by MediaServiceCore: restores the stored
 * session, runs the TV device-code sign-in (auto-opening the activation page once per code),
 * switches accounts/brand channels, links the current account to the active Nuvio One profile
 * and signs out.
 */
actual object MusicYouTubeAccount {
    private val manager = YouTubeAccountManager.also { it.ensureInitialized() }
    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    actual val state: StateFlow<YouTubeAccountState> = manager.state

    actual fun refresh() = manager.refresh()

    actual fun startSignIn() {
        manager.startSignIn { link ->
            // UIApplication.openURL must run on the main thread. Opening happens once per code.
            mainScope.launch { runCatching { openYouTubeActivatePage(link) } }
        }
    }

    actual fun cancelSignIn() = manager.cancelSignIn()

    actual fun linkToNuvioOne() = manager.linkToNuvioOne()

    actual fun selectAccount(id: Int, onDone: () -> Unit) {
        manager.selectAccount(id) {
            MusicAccountRepository.invalidate()
            mainScope.launch { onDone() }
        }
    }

    actual fun signOut(onDone: () -> Unit) {
        manager.signOut {
            MusicAccountRepository.invalidate()
            mainScope.launch { onDone() }
        }
    }
}
