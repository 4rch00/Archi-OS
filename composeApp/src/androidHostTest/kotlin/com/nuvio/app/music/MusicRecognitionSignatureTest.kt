package com.nuvio.app.music

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import java.util.zip.CRC32
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

class MusicRecognitionSignatureTest {

    private fun sine(frequencyHz: Double, sampleRate: Int, seconds: Double, amplitude: Double): ShortArray {
        val count = (sampleRate * seconds).toInt()
        return ShortArray(count) { i ->
            (amplitude * sin(2.0 * PI * frequencyHz * i / sampleRate)).roundToInt().toShort()
        }
    }

    /**
     * A tone with a single bell-shaped envelope. A steady tone never becomes a spectral peak,
     * because a peak has to stand out from the frames around it, so tests use an isolated burst.
     */
    private fun burst(frequencyHz: Double, sampleRate: Int, seconds: Double, amplitude: Double): ShortArray {
        val count = (sampleRate * seconds).toInt()
        val center = count / 2.0
        val width = sampleRate * 0.15
        return ShortArray(count) { i ->
            val envelope = kotlin.math.exp(-((i - center) * (i - center)) / (2.0 * width * width))
            (amplitude * envelope * sin(2.0 * PI * frequencyHz * i / sampleRate)).roundToInt().toShort()
        }
    }

    private fun decode(uri: String): ByteArray {
        val prefix = "data:audio/vnd.shazam.sig;base64,"
        assertTrue("Unexpected prefix in $uri", uri.startsWith(prefix))
        return Base64.getDecoder().decode(uri.removePrefix(prefix))
    }

    private fun readInt(bytes: ByteArray, offset: Int): Int =
        ByteBuffer.wrap(bytes, offset, 4).order(ByteOrder.LITTLE_ENDIAN).int

    private fun rms(values: ShortArray, from: Int, to: Int): Double {
        var sum = 0.0
        for (i in from until to) sum += values[i].toDouble() * values[i]
        return sqrt(sum / (to - from))
    }

    // Signature generator

    @Test
    fun signatureIsDataUriWithValidHeaderAndCrc() {
        val signature = MusicRecognitionSignature.fromPcm16(sine(1000.0, 16_000, 2.0, 10_000.0))
        val bytes = decode(signature)

        assertEquals(0xcafe2580.toInt(), readInt(bytes, 0))
        assertEquals(bytes.size - 48, readInt(bytes, 8))
        assertEquals(0x40000000, readInt(bytes, 48))
        assertEquals(bytes.size - 56 + 8, readInt(bytes, 52))

        val crc = CRC32()
        crc.update(bytes, 8, bytes.size - 8)
        assertEquals(crc.value.toInt(), readInt(bytes, 4))
    }

    @Test
    fun silenceProducesHeaderOnlySignature() {
        val bytes = decode(MusicRecognitionSignature.fromPcm16(ShortArray(32_000)))
        assertEquals(56, bytes.size)
    }

    @Test
    fun toneProducesPeakBandsAfterHeader() {
        val bytes = decode(MusicRecognitionSignature.fromPcm16(burst(1000.0, 16_000, 3.0, 10_000.0)))
        assertTrue("Expected peak data after the header", bytes.size > 56)

        val firstBandTag = readInt(bytes, 56)
        assertTrue(
            "First band tag was 0x${firstBandTag.toString(16)}",
            firstBandTag in 0x60030040..0x60030043
        )
    }

    @Test
    fun signatureIsDeterministicAndDependsOnInput() {
        val tone = burst(1000.0, 16_000, 3.0, 10_000.0)
        val again = burst(1000.0, 16_000, 3.0, 10_000.0)
        val other = burst(2500.0, 16_000, 3.0, 10_000.0)

        assertEquals(MusicRecognitionSignature.fromPcm16(tone), MusicRecognitionSignature.fromPcm16(again))
        assertNotEquals(MusicRecognitionSignature.fromPcm16(tone), MusicRecognitionSignature.fromPcm16(other))
    }

    @Test
    fun littleEndianBytesMatchShortSamples() {
        val samples = sine(800.0, 16_000, 1.0, 8_000.0)
        val bytes = bytesOf(samples)

        assertEquals(
            MusicRecognitionSignature.fromPcm16(samples),
            MusicRecognitionSignature.fromPcm16LittleEndian(bytes)
        )
    }

    private fun bytesOf(samples: ShortArray): ByteArray {
        val buffer = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        buffer.asShortBuffer().put(samples)
        return buffer.array()
    }

    @Test
    fun rejectsEmptyAndOddLengthInput() {
        try {
            MusicRecognitionSignature.fromPcm16(ShortArray(0))
            fail("Empty samples should be rejected")
        } catch (expected: IllegalArgumentException) {
        }
        try {
            MusicRecognitionSignature.fromPcm16LittleEndian(ByteArray(3))
            fail("Odd byte length should be rejected")
        } catch (expected: IllegalArgumentException) {
        }
    }

    // Resampler

    @Test
    fun resamplerScalesLengthToTargetRate() {
        val output = MusicRecognitionResampler.resample(ShortArray(44_100), 44_100, 16_000)
        assertEquals(16_000, output.size)
    }

    @Test
    fun resamplerKeepsSameRateAndEmptyInput() {
        val input = sine(440.0, 16_000, 0.5, 5_000.0)
        assertTrue(input.contentEquals(MusicRecognitionResampler.resample(input, 16_000, 16_000)))
        assertEquals(0, MusicRecognitionResampler.resample(ShortArray(0), 44_100, 16_000).size)
    }

    @Test
    fun resamplerPreservesDcLevel() {
        val constant = ShortArray(4_410) { 1_000 }
        val output = MusicRecognitionResampler.resample(constant, 44_100, 16_000)
        for (i in 200 until output.size - 200) {
            assertTrue("Sample $i was ${output[i]}", abs(output[i] - 1_000) <= 1)
        }
    }

    @Test
    fun resamplerKeepsFrequencyAndAmplitudeOfInBandTone() {
        val input = sine(1000.0, 44_100, 1.0, 10_000.0)
        val output = MusicRecognitionResampler.resample(input, 44_100, 16_000)

        val expectedRms = 10_000.0 / sqrt(2.0)
        val measuredRms = rms(output, 100, output.size - 100)
        assertTrue(
            "RMS $measuredRms vs expected $expectedRms",
            abs(measuredRms - expectedRms) / expectedRms < 0.05
        )

        var crossings = 0
        for (i in 1 until output.size) {
            if ((output[i - 1] < 0) != (output[i] < 0)) crossings++
        }
        // A 1 kHz tone crosses zero about 2000 times in one second.
        assertTrue("Zero crossings were $crossings", abs(crossings - 2_000) < 60)
    }

    @Test
    fun resamplerRejectsToneAboveNewNyquist() {
        // 12 kHz would alias to 4 kHz at 16 kHz if the low-pass filter were missing.
        val input = sine(12_000.0, 44_100, 1.0, 10_000.0)
        val output = MusicRecognitionResampler.resample(input, 44_100, 16_000)

        val measuredRms = rms(output, 100, output.size - 100)
        val inputRms = 10_000.0 / sqrt(2.0)
        assertTrue(
            "Aliased RMS $measuredRms should be tiny against $inputRms",
            measuredRms / inputRms < 0.02
        )
    }

    // Response parsing and request body

    @Test
    fun parsesTitleArtistAndHighResolutionCover() {
        val body = """
            {"matches":[{"id":"1"}],"track":{"key":"42","title":"Song Name",
            "subtitle":"Artist Name","images":{"coverart":"https://img.example/a.jpg",
            "coverarthq":"https://img.example/hq.jpg"}}}
        """.trimIndent()

        val match = parseMusicRecognitionResponse(body)
        assertEquals("Song Name", match?.title)
        assertEquals("Artist Name", match?.artist)
        assertEquals("https://img.example/hq.jpg", match?.coverUrl)
    }

    @Test
    fun dropsInsecureCoverUrl() {
        val body = """{"track":{"title":"Song","subtitle":"Artist","images":{"coverart":"http://img.example/a.jpg"}}}"""
        assertNull(parseMusicRecognitionResponse(body)?.coverUrl)
    }

    @Test
    fun returnsNullWithoutTrackOrTitle() {
        assertNull(parseMusicRecognitionResponse("""{"matches":[]}"""))
        assertNull(parseMusicRecognitionResponse("""{"track":{"subtitle":"Artist"}}"""))
        assertNull(parseMusicRecognitionResponse("not json"))
    }

    @Test
    fun requestBodyCarriesSignatureAndNoGeolocation() {
        val body = buildMusicRecognitionRequestBody(
            signature = "data:audio/vnd.shazam.sig;base64,AAAA",
            sampleDurationMs = 8_000L,
            timestampSeconds = 1_700_000_000L,
            timezone = "Europe/Paris",
        )
        val root = Json.parseToJsonElement(body).jsonObject

        assertFalse(root.containsKey("geolocation"))
        assertEquals("Europe/Paris", root["timezone"]?.jsonPrimitive?.content)
        val signature = root["signature"]!!.jsonObject
        assertEquals("8000", signature["samplems"]?.jsonPrimitive?.content)
        assertEquals("data:audio/vnd.shazam.sig;base64,AAAA", signature["uri"]?.jsonPrimitive?.content)
    }
}
