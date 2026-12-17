package com.nuvio.app.music

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Google Drive upload isn't wired on iOS yet: the uploader stays signed out, connect reports that
 * sign-in isn't available, and the other calls are no-ops.
 */
actual object MusicDriveUploader {
    private val _state = MutableStateFlow(MusicDriveState())
    actual val state: StateFlow<MusicDriveState> = _state.asStateFlow()

    actual fun init() {
        // Google Drive upload is Android-only for now.
    }

    actual fun connect() {
        _state.value = MusicDriveState(
            message = "Google Drive sign-in isn't available on this device yet."
        )
    }

    actual fun cancelSignIn() {
        // Nothing to cancel.
    }

    actual fun disconnect() {
        _state.value = MusicDriveState()
    }

    actual fun uploadAll() {
        // No local music uploader on iOS yet.
    }
}
