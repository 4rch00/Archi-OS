package com.nuvio.app.features.seerr

import com.nuvio.app.core.storage.ProfileScopedKey
import platform.Foundation.NSUserDefaults

internal actual object SeerrStorage {
    private const val payloadKey = "seerr_account_payload"

    actual fun loadPayload(profileId: Int): String? =
        NSUserDefaults.standardUserDefaults.stringForKey(ProfileScopedKey.of(payloadKey, profileId))

    actual fun saveFor(profileId: Int, payload: String?) {
        val key = ProfileScopedKey.of(payloadKey, profileId)
        if (payload == null) NSUserDefaults.standardUserDefaults.removeObjectForKey(key)
        else NSUserDefaults.standardUserDefaults.setObject(payload, forKey = key)
    }

    actual fun loadShared(name: String): String? = NSUserDefaults.standardUserDefaults.stringForKey("seerr_shared_$name")

    actual fun saveShared(name: String, value: String) { NSUserDefaults.standardUserDefaults.setObject(value, forKey = "seerr_shared_$name") }

    actual fun clearShared() {
        val defaults = NSUserDefaults.standardUserDefaults
        defaults.dictionaryRepresentation().keys.mapNotNull { it as? String }
            .filter { it.startsWith(payloadKey) || it.startsWith("seerr_") }.forEach { defaults.removeObjectForKey(it) }
    }

    actual fun loadOpen(): String? = NSUserDefaults.standardUserDefaults.stringForKey(ProfileScopedKey.of("seerr_open"))

    actual fun saveOpen(open: String) { NSUserDefaults.standardUserDefaults.setObject(open, forKey = ProfileScopedKey.of("seerr_open")) }
}
