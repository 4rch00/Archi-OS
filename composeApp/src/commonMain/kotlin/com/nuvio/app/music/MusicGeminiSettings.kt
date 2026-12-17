package com.nuvio.app.music

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.time.Clock

/** Per-profile Gemini suggestion preferences. The API key itself lives in [GeminiKeyStore]. */
data class GeminiSettings(
    val enabled: Boolean = true,
    val model: String = DEFAULT_MODEL,
    val shareTopArtists: Boolean = true,
    val shareLiked: Boolean = true,
    val shareRecents: Boolean = true,
    val sharePlaylists: Boolean = true,
    val lastGeneratedAtMs: Long = 0L,
    /** A short profile fingerprint so stale suggestions can be refreshed in the background. */
    val generatedForFingerprint: String = "",
) {
    companion object {
        const val DEFAULT_MODEL = "gemini-2.5-flash"
    }
}

/** Gemini preferences, keyed by profile. The key is deliberately separate: see [GeminiKeyStore]. */
internal object MusicGeminiSettings {
    private const val FILE = "nuvio_music_gemini_settings"
    private const val ENABLED = "enabled"
    private const val MODEL = "model"
    private const val SHARE_TOP_ARTISTS = "share_top_artists"
    private const val SHARE_LIKED = "share_liked"
    private const val SHARE_RECENTS = "share_recents"
    private const val SHARE_PLAYLISTS = "share_playlists"
    private const val LAST_GENERATED_AT = "last_generated_at"
    private const val FINGERPRINT = "fingerprint"

    private val lock = SynchronizedObject()
    private var initialized = false
    private val _state = MutableStateFlow(GeminiSettings())
    val state: StateFlow<GeminiSettings> = _state.asStateFlow()
    private var currentProfileId: Int = -1

    fun init() {
        synchronized(lock) {
            if (initialized) return
            initialized = true
        }
        GeminiKeyStore.init()
    }

    fun load(profileId: Int): GeminiSettings = synchronized(lock) { loadLocked(profileId) }

    private fun loadLocked(profileId: Int): GeminiSettings {
        val keyed = { name: String -> "$profileId.$name" }
        val loaded = GeminiSettings(
            enabled = MusicPrefs.getBoolean(FILE, keyed(ENABLED), true),
            model = MusicPrefs.getString(FILE, keyed(MODEL))
                ?.takeIf { it.isNotBlank() } ?: GeminiSettings.DEFAULT_MODEL,
            shareTopArtists = MusicPrefs.getBoolean(FILE, keyed(SHARE_TOP_ARTISTS), true),
            shareLiked = MusicPrefs.getBoolean(FILE, keyed(SHARE_LIKED), true),
            shareRecents = MusicPrefs.getBoolean(FILE, keyed(SHARE_RECENTS), true),
            sharePlaylists = MusicPrefs.getBoolean(FILE, keyed(SHARE_PLAYLISTS), true),
            lastGeneratedAtMs = MusicPrefs.getLong(FILE, keyed(LAST_GENERATED_AT), 0L),
            generatedForFingerprint = MusicPrefs.getString(FILE, keyed(FINGERPRINT)).orEmpty(),
        )
        currentProfileId = profileId
        _state.value = loaded
        return loaded
    }

    fun update(profileId: Int, change: (GeminiSettings) -> GeminiSettings): GeminiSettings =
        synchronized(lock) {
            val next = change(loadLocked(profileId))
            val keyed = { name: String -> "$profileId.$name" }
            MusicPrefs.putBoolean(FILE, keyed(ENABLED), next.enabled)
            MusicPrefs.putString(FILE, keyed(MODEL), next.model.takeIf { it.isNotBlank() } ?: GeminiSettings.DEFAULT_MODEL)
            MusicPrefs.putBoolean(FILE, keyed(SHARE_TOP_ARTISTS), next.shareTopArtists)
            MusicPrefs.putBoolean(FILE, keyed(SHARE_LIKED), next.shareLiked)
            MusicPrefs.putBoolean(FILE, keyed(SHARE_RECENTS), next.shareRecents)
            MusicPrefs.putBoolean(FILE, keyed(SHARE_PLAYLISTS), next.sharePlaylists)
            MusicPrefs.putLong(FILE, keyed(LAST_GENERATED_AT), next.lastGeneratedAtMs)
            MusicPrefs.putString(FILE, keyed(FINGERPRINT), next.generatedForFingerprint)
            _state.value = next
            next
        }

    fun markGenerated(profileId: Int, fingerprint: String) {
        update(profileId) {
            it.copy(
                lastGeneratedAtMs = Clock.System.now().toEpochMilliseconds(),
                generatedForFingerprint = fingerprint,
            )
        }
    }

    fun current(): GeminiSettings = _state.value
    fun currentProfile(): Int = currentProfileId
}
