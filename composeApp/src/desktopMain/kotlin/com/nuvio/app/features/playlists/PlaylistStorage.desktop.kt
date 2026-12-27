package com.nuvio.app.features.playlists

import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.core.storage.ProfileScopedKey

internal actual object PlaylistStorage {
    private const val payloadKey = "playlists_payload"
    private val store = DesktopStorage.store("nuvio_playlists")

    actual fun loadPayload(): String? =
        store.getString(ProfileScopedKey.of(payloadKey))

    actual fun savePayload(payload: String) {
        store.putString(ProfileScopedKey.of(payloadKey), payload)
    }
}
