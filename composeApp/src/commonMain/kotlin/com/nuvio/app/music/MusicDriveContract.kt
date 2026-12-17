package com.nuvio.app.music

import kotlinx.coroutines.flow.StateFlow

data class MusicDriveSignIn(
    val userCode: String,
    val url: String,
    val qrUrl: String
)

data class MusicDriveState(
    val connected: Boolean = false,
    val email: String? = null,
    val busy: Boolean = false,
    val message: String? = null,
    val signIn: MusicDriveSignIn? = null,
    val uploaded: Int = 0,
    val total: Int = 0,
    val folderUrl: String? = null
)

/**
 * Copies local music into the user's Google Drive.
 *
 * Uses the same "TVs and limited input devices" OAuth client as the Live TV settings backup:
 * the TV shows a code, the user approves on their phone, and the app creates a "Nuvio Music"
 * folder in their own Drive. The `drive.file` scope means the app can only see files it created.
 *
 * Android runs the device-code sign-in and uploads; iOS has no Google Drive upload wired yet,
 * so it stays signed out and reports that sign-in isn't available.
 */
expect object MusicDriveUploader {
    val state: StateFlow<MusicDriveState>

    fun init()

    fun connect()

    fun cancelSignIn()

    fun disconnect()

    fun uploadAll()
}
