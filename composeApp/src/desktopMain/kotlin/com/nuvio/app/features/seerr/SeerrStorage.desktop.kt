package com.nuvio.app.features.seerr

import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.core.storage.ProfileScopedKey

internal actual object SeerrStorage {
    private const val payloadKey = "seerr_account_payload"
    private val store = DesktopStorage.store("nuvio_seerr_account")

    actual fun loadPayload(profileId: Int): String? =
        store.getString(ProfileScopedKey.of(payloadKey, profileId))

    actual fun savePayload(payload: String) {
        store.putString(ProfileScopedKey.of(payloadKey), payload)
    }
}
