package com.nuvio.app.features.player.desktop

import com.nuvio.app.core.storage.DesktopStorage
import javax.swing.Timer

internal object DesktopPlayerVolumeStorage {
    private const val VolumeLevelKey = "volume_level"
    private const val PersistDelayMs = 250

    private val store = DesktopStorage.store("nuvio_player_runtime")

    private var pendingVolumeLevel: Float? = null

    private val persistTimer = Timer(PersistDelayMs) {
        pendingVolumeLevel?.let { level ->
            store.putFloat(VolumeLevelKey, level)
            pendingVolumeLevel = null
        }
    }.apply {
        isRepeats = false
    }

    /** Silence does not outlive the app: it would look like broken sound the next day. */
    fun loadVolumeLevel(): Float? =
        store.getFloat(VolumeLevelKey)?.coerceDesktopPlayerVolumeLevel()?.takeIf { it > 0.03f }

    fun saveVolumeLevel(level: Float) {
        pendingVolumeLevel = level.coerceDesktopPlayerVolumeLevel()
        persistTimer.restart()
    }
}
