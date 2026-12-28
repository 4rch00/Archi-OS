package com.nuvio.app.features.seerr

import com.nuvio.app.core.storage.ProfileScopedKey
import platform.Foundation.NSUserDefaults

internal actual object SeerrStorage {
    private const val payloadKey = "seerr_account_payload"

    actual fun loadPayload(profileId: Int): String? =
        NSUserDefaults.standardUserDefaults.stringForKey(ProfileScopedKey.of(payloadKey, profileId))

    actual fun savePayload(payload: String) {
        NSUserDefaults.standardUserDefaults.setObject(payload, forKey = ProfileScopedKey.of(payloadKey))
    }

    actual fun loadOpen(): String? = NSUserDefaults.standardUserDefaults.stringForKey(ProfileScopedKey.of("seerr_open"))

    actual fun saveOpen(open: String) { NSUserDefaults.standardUserDefaults.setObject(open, forKey = ProfileScopedKey.of("seerr_open")) }
}
