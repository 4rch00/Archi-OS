package com.nuvio.app.features.seerr

import android.content.Context
import android.content.SharedPreferences
import com.nuvio.app.core.storage.ProfileScopedKey

internal actual object SeerrStorage {
    private const val preferencesName = "nuvio_seerr_account"
    private const val payloadKey = "seerr_account_payload"

    private var preferences: SharedPreferences? = null

    fun initialize(context: Context) {
        preferences = context.getSharedPreferences(preferencesName, Context.MODE_PRIVATE)
    }

    actual fun loadPayload(profileId: Int): String? =
        preferences?.getString(ProfileScopedKey.of(payloadKey, profileId), null)

    actual fun savePayload(payload: String) {
        preferences
            ?.edit()
            ?.putString(ProfileScopedKey.of(payloadKey), payload)
            ?.apply()
    }

    actual fun loadOpen(): String? = preferences?.getString(ProfileScopedKey.of("seerr_open"), null)

    actual fun saveOpen(open: String) { preferences?.edit()?.putString(ProfileScopedKey.of("seerr_open"), open)?.apply() }
}
