package com.nuvio.app.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MusicQualityBadgeTest {

    private fun badge(
        codec: String?,
        bitrateKbps: Int? = null,
        sampleRateHz: Int? = null,
        bitDepth: Int? = null,
        isLossless: Boolean = false,
    ) = musicQualityBadge(codec, bitrateKbps, sampleRateHz, bitDepth, isLossless)

    // ---- lossless ----

    @Test
    fun cdQualityFlacIsLossless() {
        assertEquals(MusicQualityBadge.LOSSLESS, badge("flac", bitrateKbps = 900, sampleRateHz = 44_100, bitDepth = 16))
    }

    @Test
    fun alacAtCdQualityIsLosslessWhenDepthIsUnknown() {
        assertEquals(MusicQualityBadge.LOSSLESS, badge("alac", sampleRateHz = 44_100))
    }

    @Test
    fun twentyFourBitIsHiRes() {
        assertEquals(MusicQualityBadge.HI_RES, badge("flac", sampleRateHz = 44_100, bitDepth = 24))
    }

    @Test
    fun ninetySixKilohertzIsHiRes() {
        assertEquals(MusicQualityBadge.HI_RES, badge("flac", sampleRateHz = 96_000, bitDepth = 16))
    }

    @Test
    fun fortyEightKilohertzLosslessIsHiResBecauseItIsAboveCdRate() {
        assertEquals(MusicQualityBadge.HI_RES, badge("flac", sampleRateHz = 48_000))
    }

    @Test
    fun losslessMimeTypeCountsAsLossless() {
        assertEquals(MusicQualityBadge.LOSSLESS, badge("audio/x-flac", sampleRateHz = 44_100))
    }

    @Test
    fun pcmCodecCountsAsLossless() {
        assertEquals(MusicQualityBadge.LOSSLESS, badge("pcm_s16le", sampleRateHz = 44_100, bitDepth = 16))
    }

    @Test
    fun losslessSourceIsLosslessEvenWhenTheCodecIsLossy() {
        assertEquals(MusicQualityBadge.LOSSLESS, badge("mp4a.40.2", bitrateKbps = 256, sampleRateHz = 44_100, isLossless = true))
    }

    @Test
    fun losslessSourceAboveCdRateIsHiRes() {
        assertEquals(MusicQualityBadge.HI_RES, badge(null, sampleRateHz = 96_000, isLossless = true))
    }

    // ---- lossy ----

    @Test
    fun opusAtAboutOneTwentyEightIsHigh() {
        assertEquals(MusicQualityBadge.HIGH, badge("opus", bitrateKbps = 128))
    }

    @Test
    fun aacAtTwoFiftySixIsHigh() {
        assertEquals(MusicQualityBadge.HIGH, badge("mp4a.40.2", bitrateKbps = 256))
    }

    @Test
    fun justUnderTheHighLineIsStandard() {
        assertEquals(MusicQualityBadge.STANDARD, badge("opus", bitrateKbps = 119))
    }

    @Test
    fun lowBitrateIsStandard() {
        assertEquals(MusicQualityBadge.STANDARD, badge("mp4a.40.2", bitrateKbps = 96))
    }

    @Test
    fun lossyStreamWithoutBitrateIsNull() {
        assertNull(badge("opus", bitrateKbps = null))
    }

    @Test
    fun zeroBitrateIsNull() {
        assertNull(badge("opus", bitrateKbps = 0))
    }

    // ---- unknown ----

    @Test
    fun noCodecAndNoLosslessFlagIsNull() {
        assertNull(badge(null, bitrateKbps = 256))
    }

    @Test
    fun blankCodecIsNull() {
        assertNull(badge("  ", bitrateKbps = 256))
    }
}
