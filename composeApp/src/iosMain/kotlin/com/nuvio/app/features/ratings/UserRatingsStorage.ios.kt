package com.nuvio.app.features.ratings

import platform.Foundation.NSUserDefaults

internal actual object UserRatingsStorage {
    private val preferences = NSUserDefaults(suiteName = "nuvio_user_ratings")

    private fun key(profileId: Int) = "disabled_providers_$profileId"

    private fun enabledKey(profileId: Int) = "in_app_rating_enabled_$profileId"

    actual fun loadDisabledProviders(profileId: Int): String? =
        preferences.stringForKey(key(profileId))

    actual fun saveDisabledProviders(profileId: Int, value: String) {
        preferences.setObject(value, key(profileId))
    }

    actual fun loadInAppRatingEnabled(profileId: Int): Boolean? {
        val defaultsKey = enabledKey(profileId)
        return if (preferences.objectForKey(defaultsKey) != null) {
            preferences.boolForKey(defaultsKey)
        } else {
            null
        }
    }

    actual fun saveInAppRatingEnabled(profileId: Int, enabled: Boolean) {
        preferences.setBool(enabled, enabledKey(profileId))
    }
}
