package com.nuvio.app.features.settings

import platform.Foundation.NSUserDefaults

// Test-build backing: payload lives in defaults instead of a cache file.
internal actual object ProfileTitleFactsStorage {
    private const val payloadKey = "profile_title_facts_payload"

    actual fun load(): String? =
        NSUserDefaults.standardUserDefaults.stringForKey(payloadKey)

    actual fun save(payload: String) {
        NSUserDefaults.standardUserDefaults.setObject(payload, forKey = payloadKey)
    }
}
