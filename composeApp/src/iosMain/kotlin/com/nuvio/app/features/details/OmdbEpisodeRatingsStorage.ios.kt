package com.nuvio.app.features.details

import platform.Foundation.NSUserDefaults

actual object OmdbEpisodeRatingsStorage {
    private const val payloadKey = "omdb_episode_ratings_cache"

    private val preferences = NSUserDefaults(suiteName = "nuvio_omdb_episode_ratings")

    actual fun loadPayload(): String? = preferences.stringForKey(payloadKey)

    actual fun savePayload(payload: String) {
        preferences.setObject(payload, payloadKey)
    }
}
