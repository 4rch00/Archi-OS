package com.nuvio.app.music

import com.nuvio.app.youtube.YouTubeAccountState
import kotlinx.coroutines.flow.StateFlow

/**
 * Music's window onto the YouTube account: the Music account panel and the account header use the
 * same device-code sign-in as OneTube. Android backs this with OneTube's
 * `YouTubeAccountViewModel`; iOS backs it with the shared TV device-code engine in
 * `com.nuvio.app.youtube.account.YouTubeAccountManager`.
 */
expect object MusicYouTubeAccount {
    val state: StateFlow<YouTubeAccountState>

    fun refresh()

    fun startSignIn()

    fun cancelSignIn()

    fun linkToNuvioOne()

    fun selectAccount(id: Int, onDone: () -> Unit = {})

    fun signOut(onDone: () -> Unit = {})
}
