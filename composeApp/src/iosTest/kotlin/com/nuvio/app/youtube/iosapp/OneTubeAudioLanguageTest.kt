package com.nuvio.app.youtube.iosapp

import com.nuvio.app.core.youtube.YtAudioTrack
import com.nuvio.app.core.youtube.YtStreamFormat
import kotlin.test.Test
import kotlin.test.assertEquals

class OneTubeAudioLanguageTest {
    private fun track(language: String?, name: String = "Audio"): YtAudioTrack = YtAudioTrack(
        id = "track",
        name = name,
        language = language,
        isDefault = true,
        stream = YtStreamFormat(
            itag = 140,
            url = "https://example.test/audio",
            mimeType = "audio/mp4; codecs=\"mp4a.40.2\"",
            bitrate = 128_000,
        ),
    )

    @Test
    fun `full language tag also adds its primary subtag`() {
        assertEquals(listOf("en-US", "en"), audioLanguagePreferences(track("en-US")))
        assertEquals(listOf("pt-BR", "pt"), audioLanguagePreferences(track("pt_BR")))
    }

    @Test
    fun `short language tag is kept once`() {
        assertEquals(listOf("en"), audioLanguagePreferences(track("en")))
    }

    @Test
    fun `blank unknown and undetermined tags are ignored`() {
        assertEquals(emptyList(), audioLanguagePreferences(track(null)))
        assertEquals(emptyList(), audioLanguagePreferences(track("   ")))
        assertEquals(emptyList(), audioLanguagePreferences(track("und")))
        assertEquals(emptyList(), audioLanguagePreferences(track("unknown")))
        assertEquals(emptyList(), audioLanguagePreferences(track("auto")))
        assertEquals(emptyList(), audioLanguagePreferences(null))
    }

    @Test
    fun `a display name is not used as a language tag`() {
        assertEquals(emptyList(), audioLanguagePreferences(track(null, "English")))
        assertEquals(emptyList(), audioLanguagePreferences(track("und", "Spanish")))
    }

    @Test
    fun `non-default track keeps its language preference`() {
        val explicit = track("fr-FR").copy(id = "fr", isDefault = false)
        assertEquals(listOf("fr-FR", "fr"), audioLanguagePreferences(explicit))
    }
}
