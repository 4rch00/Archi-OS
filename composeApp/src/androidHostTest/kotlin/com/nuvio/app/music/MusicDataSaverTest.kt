package com.nuvio.app.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The pure decisions Data saver makes: what counts as mobile data, the quality cap and the transfer gate. */
class MusicDataSaverTest {

    // ---- mobile data ----

    @Test
    fun aCellularNetworkIsMobileData() {
        assertTrue(MusicDataSaverPolicy.isMobileData(metered = true, cellular = true))
        // a cellular network that claims to be unmetered is still the phone's own data plan
        assertTrue(MusicDataSaverPolicy.isMobileData(metered = false, cellular = true))
    }

    @Test
    fun aMeteredWifiHotspotIsMobileData() {
        assertTrue(MusicDataSaverPolicy.isMobileData(metered = true, cellular = false))
    }

    @Test
    fun anUnmeteredWifiIsNotMobileData() {
        assertFalse(MusicDataSaverPolicy.isMobileData(metered = false, cellular = false))
    }

    // ---- when it saves ----

    @Test
    fun itSavesOnlyWhenOnAndOnMobileData() {
        assertTrue(MusicDataSaverPolicy.active(enabled = true, onMobileData = true))
        assertFalse(MusicDataSaverPolicy.active(enabled = true, onMobileData = false))
        assertFalse(MusicDataSaverPolicy.active(enabled = false, onMobileData = true))
        assertFalse(MusicDataSaverPolicy.active(enabled = false, onMobileData = false))
    }

    // ---- quality cap ----

    @Test
    fun theCapIsTheLowTier() {
        assertEquals(MusicAudioQuality.LOW, MusicDataSaverPolicy.CAP_QUALITY)
    }

    @Test
    fun savingHoldsHighAndMediumDownToLow() {
        assertEquals(MusicAudioQuality.LOW, MusicDataSaverPolicy.effectiveQuality(MusicAudioQuality.HIGH, saving = true))
        assertEquals(MusicAudioQuality.LOW, MusicDataSaverPolicy.effectiveQuality(MusicAudioQuality.MEDIUM, saving = true))
    }

    @Test
    fun savingNeverRaisesAQuality() {
        assertEquals(MusicAudioQuality.LOW, MusicDataSaverPolicy.effectiveQuality(MusicAudioQuality.LOW, saving = true))
    }

    @Test
    fun withoutSavingTheChosenQualityStands() {
        MusicAudioQuality.entries.forEach { quality ->
            assertEquals(quality, MusicDataSaverPolicy.effectiveQuality(quality, saving = false))
        }
    }

    @Test
    fun theCappedQualityIsTheLowestBitrate() {
        val capped = MusicDataSaverPolicy.effectiveQuality(MusicAudioQuality.HIGH, saving = true)
        assertEquals(MusicAudioQuality.entries.minOf { it.maxKbps }, capped.maxKbps)
    }

    // ---- downloads and uploads ----

    @Test
    fun downloadsWaitForWifiWhenEitherSwitchIsOn() {
        assertTrue(MusicDataSaverPolicy.downloadsWaitForWifi(wifiOnlyChosen = true, dataSaverEnabled = false))
        assertTrue(MusicDataSaverPolicy.downloadsWaitForWifi(wifiOnlyChosen = false, dataSaverEnabled = true))
        assertTrue(MusicDataSaverPolicy.downloadsWaitForWifi(wifiOnlyChosen = true, dataSaverEnabled = true))
        assertFalse(MusicDataSaverPolicy.downloadsWaitForWifi(wifiOnlyChosen = false, dataSaverEnabled = false))
    }

    @Test
    fun noTransferStartsOnMobileDataWhileSaving() {
        assertFalse(MusicDataSaverPolicy.allowsTransfers(saving = true, wifiOnlyChosen = false, onMobileData = true))
        assertFalse(MusicDataSaverPolicy.allowsTransfers(saving = true, wifiOnlyChosen = true, onMobileData = true))
    }

    @Test
    fun wifiOnlyAloneAlsoHoldsTransfersOnMobileData() {
        assertFalse(MusicDataSaverPolicy.allowsTransfers(saving = false, wifiOnlyChosen = true, onMobileData = true))
    }

    @Test
    fun transfersRunOnWifiAndWhenNothingHoldsThem() {
        assertTrue(MusicDataSaverPolicy.allowsTransfers(saving = false, wifiOnlyChosen = true, onMobileData = false))
        assertTrue(MusicDataSaverPolicy.allowsTransfers(saving = false, wifiOnlyChosen = false, onMobileData = true))
        assertTrue(MusicDataSaverPolicy.allowsTransfers(saving = false, wifiOnlyChosen = false, onMobileData = false))
    }

    // ---- previews and artwork ----

    @Test
    fun videoPreviewsAndArtworkPrefetchAreSkippedOnlyWhileSaving() {
        assertFalse(MusicDataSaverPolicy.allowsVideoPreviews(saving = true))
        assertTrue(MusicDataSaverPolicy.allowsVideoPreviews(saving = false))
        assertFalse(MusicDataSaverPolicy.allowsArtworkPrefetch(saving = true))
        assertTrue(MusicDataSaverPolicy.allowsArtworkPrefetch(saving = false))
    }
}
