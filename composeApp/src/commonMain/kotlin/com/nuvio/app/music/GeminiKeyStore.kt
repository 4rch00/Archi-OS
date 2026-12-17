package com.nuvio.app.music

import com.nuvio.app.core.sync.ProviderCredentialExternal

/**
 * The Gemini API key for each profile, kept in the secure Music preferences.
 *
 * The key rides the same per-profile provider-credential sync as the other integration keys, so
 * a listener does not have to type it again on another device. It is never shown again after
 * saving and never written to logs.
 */
internal object GeminiKeyStore {
    private const val SECURE_PREFS = "nuvio_music_gemini_secure"
    private const val PLAIN_PREFS = "nuvio_music_gemini_plain"

    private var initialized = false

    fun init() {
        if (initialized) return
        MusicPrefs.openSecure(SECURE_PREFS, PLAIN_PREFS)
        ProviderCredentialExternal.geminiKeyProvider = { read(it) }
        ProviderCredentialExternal.geminiKeyWriter = { profileId, value ->
            write(profileId, value, notify = false)
        }
        ProviderCredentialExternal.geminiProfileRemover = { profileId ->
            write(profileId, null, notify = false)
        }
        initialized = true
    }

    fun read(profileId: Int): String? =
        MusicPrefs.getString(SECURE_PREFS, key(profileId))?.trim()?.takeIf { it.isNotBlank() }

    fun write(profileId: Int, key: String?, notify: Boolean = true) {
        val value = key?.trim()?.takeIf { it.isNotBlank() }
        if (value == null) {
            MusicPrefs.remove(SECURE_PREFS, key(profileId))
        } else {
            MusicPrefs.putString(SECURE_PREFS, key(profileId), value)
        }
        if (notify) ProviderCredentialExternal.notifyChanged()
    }

    private fun key(profileId: Int): String = "key_$profileId"
}
