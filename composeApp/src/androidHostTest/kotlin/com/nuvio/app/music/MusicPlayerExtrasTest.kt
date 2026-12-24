package com.nuvio.app.music

import androidx.media3.common.C
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicPlayerExtrasTest {

    // ---- bit depth ----

    @Test
    fun pcmEncodingsMapToTheirBitDepth() {
        assertEquals(16, bitDepthOf(C.ENCODING_PCM_16BIT, "audio/flac"))
        assertEquals(24, bitDepthOf(C.ENCODING_PCM_24BIT, "audio/flac"))
        assertEquals(32, bitDepthOf(C.ENCODING_PCM_32BIT, "audio/raw"))
        assertEquals(32, bitDepthOf(C.ENCODING_PCM_FLOAT, "audio/raw"))
        assertEquals(8, bitDepthOf(C.ENCODING_PCM_8BIT, null))
    }

    @Test
    fun lossyCodecsAndUnknownEncodingsHaveNoBitDepth() {
        assertNull(bitDepthOf(C.ENCODING_PCM_16BIT, "audio/mp4a-latm"))
        assertNull(bitDepthOf(C.ENCODING_PCM_16BIT, "Audio/Opus"))
        assertNull(bitDepthOf(C.ENCODING_INVALID, "audio/flac"))
        assertNull(bitDepthOf(C.ENCODING_INVALID, null))
    }

    @Test
    fun qualityChipJoinsDepthAndRate() {
        assertEquals("24-BIT · 96 KHZ", npQualityDetail("24-bit", "96 kHz"))
        assertEquals("44.1 KHZ", npQualityDetail(null, "44.1 kHz"))
        assertEquals("16-BIT", npQualityDetail("16-bit", null))
        assertNull(npQualityDetail(null, null))
        assertNull(npQualityDetail(" ", ""))
    }

    // ---- spacing ----

    @Test
    fun comfortableKeepsTheDesignValuesAndCompactIsAboutAFifthTighter() {
        assertEquals(1f, MusicPlayerSpacing.COMFORTABLE.scale, 0f)
        assertEquals(10f, scaledGapDp(10f, MusicPlayerSpacing.COMFORTABLE.scale), 0.001f)
        assertEquals(8f, scaledGapDp(10f, MusicPlayerSpacing.COMPACT.scale), 0.001f)
    }

    @Test
    fun spacingScaleIsHeldInASafeRange() {
        assertEquals(5f, scaledGapDp(10f, 0.1f), 0.001f)
        assertEquals(10f, scaledGapDp(10f, 3f), 0.001f)
    }

    @Test
    fun artworkAreaShrinksWithCompactSpacing() {
        val comfortable = nowPlayingArtHeightDp(800f)
        val compact = nowPlayingArtHeightDp(800f, MusicPlayerSpacing.COMPACT.scale)
        assertEquals(540.8f, comfortable, 0.01f)
        assertEquals(comfortable * 0.8f, compact, 0.01f)
        assertEquals(560f, nowPlayingArtHeightDp(1200f), 0.01f)
    }

    // ---- turntable ----

    @Test
    fun recordSpinsAndArmRestsAsTheMotionSettingSays() {
        assertEquals(1f, recordSpinTarget(playing = true, motionScale = 1f), 0f)
        assertEquals(0f, recordSpinTarget(playing = false, motionScale = 1f), 0f)
        assertEquals(0f, recordSpinTarget(playing = true, motionScale = 0f), 0f)
        assertEquals(1f, tonearmTarget(playing = true, motionScale = 1f), 0f)
        assertEquals(0f, tonearmTarget(playing = false, motionScale = 1f), 0f)
        // with animation off the arm rests on the record, playing or not
        assertEquals(1f, tonearmTarget(playing = false, motionScale = 0f), 0f)
    }

    @Test
    fun recordLeavesRoomForTheArm() {
        assertEquals(280.8f, turntableDiameterDp(360f, 400f), 0.01f)
        assertEquals(200f, turntableDiameterDp(360f, 200f), 0.01f)
        assertEquals(0f, turntableDiameterDp(360f, -10f), 0f)
    }

    // ---- swiping back ----

    @Test
    fun aSwipeBackCountsPastHalfwayOrWhenFlicked() {
        assertTrue(npPulledBack(pulled = -0.6f, speed = 0f))
        assertTrue(npPulledBack(pulled = -0.1f, speed = -2f))
        assertFalse(npPulledBack(pulled = -0.3f, speed = 0f))
        assertFalse(npPulledBack(pulled = -0.01f, speed = -2f))
        assertFalse(npPulledBack(pulled = 0.6f, speed = 2f))
    }

    // ---- provider choice ----

    private val addons = listOf(
        ProviderAddon("a1", "Alpha", enabled = true, requiresLossless = false),
        ProviderAddon("a2", "Beta", enabled = false, requiresLossless = false),
        ProviderAddon("a3", "Gamma", enabled = true, requiresLossless = true),
    )

    private fun options(
        videoId: String = "dQw4w9WgXcQ",
        isVideo: Boolean = false,
        isLocal: Boolean = false,
        monochrome: Boolean = false,
        dataSaver: Boolean = false,
        list: List<ProviderAddon> = addons,
    ) = streamProviderOptions(videoId, isVideo, isLocal, monochrome, dataSaver, list)

    @Test
    fun youtubeSongListsEnabledSourcesInTheirUsualOrder() {
        val ids = options(monochrome = true).map { it.id }
        assertEquals(listOf("youtube", "monochrome", "addon:a1", "addon:a3"), ids)
    }

    @Test
    fun everyEnabledAddonIsListedWhateverTheOutputIs() {
        // Gamma asks for a lossless output; it still shows, so the pick never depends on what is plugged in
        assertTrue(options().any { it.id == "addon:a3" })
        assertFalse(options().any { it.id == "addon:a2" })
    }

    @Test
    fun aMusicVideoListsTheAddonsToo() {
        assertTrue(options(isVideo = true).any { it.id == "addon:a1" })
    }

    @Test
    fun dataSaverHidesTheLosslessSource() {
        assertFalse(options(monochrome = true, dataSaver = true).any { it.id == "monochrome" })
    }

    @Test
    fun nothingToSwitchToMeansNoList() {
        assertTrue(options(list = emptyList()).isEmpty())
    }

    @Test
    fun theListenersOwnFilesHaveNoAlternatives() {
        assertTrue(options(isLocal = true).isEmpty())
        assertTrue(options(videoId = "local:12").isEmpty())
        assertTrue(options(videoId = "webdav:abc").isEmpty())
        assertTrue(options(videoId = "navidrome:9").isEmpty())
    }

    @Test
    fun anAddonsSongListsTheSameSourcesAsAnyOther() {
        val list = options(videoId = MusicAddonRegistry.TRACK_PREFIX + "a1:xyz", monochrome = true)
        assertEquals(listOf("youtube", "monochrome", "addon:a1", "addon:a3"), list.map { it.id })
        // it starts out marked as playing from its own addon
        assertEquals("addon:a1", shownProviderId(null, "Alpha", list))
    }

    @Test
    fun activeProviderIsFoundByTheNameThePlayerReports() {
        val list = options(monochrome = true)
        assertEquals("youtube", activeProviderId("YouTube", list))
        assertEquals("monochrome", activeProviderId("monochrome", list))
        assertEquals("addon:a1", activeProviderId(" Alpha ", list))
        assertNull(activeProviderId("WebDAV", list))
        assertNull(activeProviderId(null, list))
    }

    @Test
    fun thePickedSourceStaysMarkedEvenWhenAnotherOnePlayed() {
        val list = options(monochrome = true)
        // Monochrome was picked, had nothing, and YouTube played: Monochrome is still the marked row
        assertEquals("monochrome", shownProviderId("monochrome", "YouTube", list))
        assertEquals("youtube", shownProviderId(null, "YouTube", list))
        // a pick that is not in the list (the source is off) falls back to what is playing
        assertEquals("youtube", shownProviderId("addon:zzz", "YouTube", list))
    }

    @Test
    fun aRememberedPickIsKeptWhileItsSourceIsOffAndDroppedWhenItIsRemoved() {
        assertEquals(PickState.READY, pickState("youtube", false, false, addons))
        assertEquals(PickState.READY, pickState("monochrome", true, false, addons))
        assertEquals(PickState.PAUSED, pickState("monochrome", false, false, addons))
        assertEquals(PickState.PAUSED, pickState("monochrome", true, true, addons))
        assertEquals(PickState.READY, pickState("addon:a1", false, false, addons))
        assertEquals(PickState.PAUSED, pickState("addon:a2", false, false, addons))
        assertEquals(PickState.READY, pickState("addon:a3", false, false, addons))
        assertEquals(PickState.GONE, pickState("addon:zzz", false, false, addons))
    }

    @Test
    fun aMissedPickFallsToTheOtherLosslessSourcesBeforeYoutube() {
        assertEquals(listOf("youtube"), pickChain("youtube", true, addons))
        // Alpha is not a lossless source, Gamma is: after the pick come Monochrome and Gamma, never Beta (off)
        assertEquals(listOf("addon:a1", "monochrome", "addon:a3"), pickChain("addon:a1", true, addons))
        assertEquals(listOf("monochrome", "addon:a3"), pickChain("monochrome", true, addons))
        assertEquals(listOf("addon:a3", "monochrome"), pickChain("addon:a3", true, addons))
        assertEquals(listOf("addon:a3"), pickChain("addon:a3", false, addons))
    }

    @Test
    fun aFoundStreamIsTrustedForLessTimeThanAMiss() {
        assertTrue(probeAnswerUsable(found = true, ageMs = 2 * 60_000L))
        assertFalse(probeAnswerUsable(found = true, ageMs = 4 * 60_000L))
        assertTrue(probeAnswerUsable(found = false, ageMs = 4 * 60_000L))
        assertFalse(probeAnswerUsable(found = false, ageMs = 6 * 60_000L))
        assertFalse(probeAnswerUsable(found = true, ageMs = -1L))
    }

    @Test
    fun addonProviderIdsRoundTrip() {
        assertEquals("a1", MusicProviderIds.addonConfigId(MusicProviderIds.addon("a1")))
        assertNull(MusicProviderIds.addonConfigId("youtube"))
        assertNull(MusicProviderIds.addonConfigId("addon:"))
    }

    // ---- a forced source lasts for one song ----

    @Test
    fun forcedChoiceAppliesOnlyToItsOwnSong() {
        val forced = ForcedProvider("song-1", "monochrome")
        assertEquals("monochrome", forcedProviderFor(forced, "song-1"))
        assertNull(forcedProviderFor(forced, "song-2"))
        assertNull(forcedProviderFor(null, "song-1"))
    }

    @Test
    fun theLastPickedSourceCarriesOverToTheNextSongs() {
        val forced = ForcedProvider("song-1", "monochrome")
        assertEquals("monochrome", pickedProviderFor(forced, "monochrome", "song-1"))
        assertEquals("monochrome", pickedProviderFor(forced, "monochrome", "song-2"))
        assertEquals("monochrome", pickedProviderFor(null, "monochrome", "song-3"))
        assertNull(pickedProviderFor(null, null, "song-3"))
        assertNull(pickedProviderFor(null, " ", "song-3"))
    }

    @Test
    fun aSongsOwnPickBeatsTheLastOne() {
        val forced = ForcedProvider("song-1", "youtube")
        assertEquals("youtube", pickedProviderFor(forced, "monochrome", "song-1"))
    }

    @Test
    fun forcedChoiceGoesStaleWhenAnotherSongPlays() {
        val forced = ForcedProvider("song-1", "youtube")
        assertFalse(forcedProviderIsStale(forced, "song-1"))
        assertTrue(forcedProviderIsStale(forced, "song-2"))
        assertFalse(forcedProviderIsStale(null, "song-2"))
    }
}
