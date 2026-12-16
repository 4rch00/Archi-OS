package com.nuvio.app.features.details

import platform.Foundation.NSUserDefaults

actual object OmdbSettingsStorage {
    private const val apiKeyKey = "omdb_api_key"

    private val preferences = NSUserDefaults(suiteName = "nuvio_omdb_settings")

    actual fun loadApiKey(): String? = preferences.stringForKey(apiKeyKey)

    actual fun saveApiKey(apiKey: String) {
        preferences.setObject(apiKey, apiKeyKey)
    }
}
