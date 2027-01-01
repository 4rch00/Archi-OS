package com.nuvio.app.features.franchise

import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.core.storage.ProfileScopedKey

internal actual object FranchiseStorage {
    private const val payloadKey = "franchises_payload"
    private val store = DesktopStorage.store("nuvio_franchises")

    actual fun loadPayload(): String? =
        store.getString(ProfileScopedKey.of(payloadKey))

    actual fun savePayload(payload: String) {
        store.putString(ProfileScopedKey.of(payloadKey), payload)
    }
}
