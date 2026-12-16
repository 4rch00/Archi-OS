package com.nuvio.app.features.discord

import platform.Foundation.NSUserDefaults

internal actual object DiscordRpcStorage {
    private const val settingsKey = "settings_payload"
    private const val userKey = "user_payload"
    private const val tokenKey = "token"

    private val preferences = NSUserDefaults(suiteName = "nuvio_discord_rpc")

    actual fun loadSettingsPayload(): String? = preferences.stringForKey(settingsKey)

    actual fun saveSettingsPayload(payload: String) {
        preferences.setObject(payload, settingsKey)
    }

    actual fun loadUserPayload(): String? = preferences.stringForKey(userKey)

    actual fun saveUserPayload(payload: String?) {
        if (payload == null) {
            preferences.removeObjectForKey(userKey)
        } else {
            preferences.setObject(payload, userKey)
        }
    }

    // Test-build stub: the token is stored unencrypted on iOS for now.
    actual fun loadToken(): String? = preferences.stringForKey(tokenKey)

    actual fun saveToken(token: String?) {
        if (token.isNullOrBlank()) {
            preferences.removeObjectForKey(tokenKey)
        } else {
            preferences.setObject(token, tokenKey)
        }
    }
}
