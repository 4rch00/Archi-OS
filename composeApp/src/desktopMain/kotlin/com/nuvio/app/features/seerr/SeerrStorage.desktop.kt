package com.nuvio.app.features.seerr

import com.nuvio.app.core.storage.DesktopStorage
import com.nuvio.app.core.storage.ProfileScopedKey

internal actual object SeerrStorage {
    private const val payloadKey = "seerr_account_payload"
    private val store = DesktopStorage.store("nuvio_seerr_account")

    actual fun loadPayload(profileId: Int): String? =
        store.getString(ProfileScopedKey.of(payloadKey, profileId))

    actual fun saveFor(profileId: Int, payload: String?) {
        val key = ProfileScopedKey.of(payloadKey, profileId)
        if (payload == null) store.remove(key) else store.putString(key, payload)
    }

    actual fun loadShared(name: String): String? = store.getString("shared_$name")

    actual fun saveShared(name: String, value: String) { store.putString("shared_$name", value) }

    actual fun clearShared() { store.clear() }

    actual fun loadOpen(): String? = store.getString(ProfileScopedKey.of("seerr_open"))

    actual fun saveOpen(open: String) { store.putString(ProfileScopedKey.of("seerr_open"), open) }
}
