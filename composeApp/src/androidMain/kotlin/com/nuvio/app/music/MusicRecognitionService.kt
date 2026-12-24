// Adapted from Mochy Music (https://github.com/realidkroo/Mochy-Music), GPL-3.0.
// The recognition endpoint is an unofficial, undocumented Shazam discovery endpoint. It is not a
// supported public API and may stop working or change at any time.

package com.nuvio.app.music

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.TimeUnit

/** A song the recognition service matched. */
internal data class MusicRecognitionMatch(
    val title: String,
    val artist: String,
    val coverUrl: String?,
)

/** What one listen-and-recognize attempt ended with. The sheet maps these to user text. */
internal sealed interface MusicRecognitionOutcome {
    data class Found(val match: MusicRecognitionMatch) : MusicRecognitionOutcome
    data object NoMatch : MusicRecognitionOutcome
    data object MicDenied : MusicRecognitionOutcome
    data object MicUnavailable : MusicRecognitionOutcome
    data object NoNetwork : MusicRecognitionOutcome
    data object ServiceBusy : MusicRecognitionOutcome
    data object ServiceUnavailable : MusicRecognitionOutcome
    data object Failed : MusicRecognitionOutcome
}

/**
 * Records a short clip from the microphone, fingerprints it on-device, and asks the unofficial
 * recognition endpoint which song it is. Recorded audio lives only in local variables for the
 * duration of one call and is never logged or written to disk.
 */
internal object MusicRecognitionService {

    private const val RECORD_SAMPLE_RATE = 44_100
    private const val RECORD_CHANNEL = AudioFormat.CHANNEL_IN_MONO
    private const val RECORD_ENCODING = AudioFormat.ENCODING_PCM_16BIT
    private const val RECORD_DURATION_MS = 8_000L

    private const val ENDPOINT_BASE = "https://amp.shazam.com/discovery/v5/en/US/android/-/tag/"
    private const val USER_AGENT = "Nuvio/1.0 (Android; music recognition)"
    private val JSON_MEDIA_TYPE = "application/json".toMediaType()

    // One recording at a time. A second tap waits for the first to finish.
    private val lock = Mutex()

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    fun hasRecordPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

    suspend fun recognize(context: Context): MusicRecognitionOutcome = lock.withLock {
        if (!hasRecordPermission(context)) return@withLock MusicRecognitionOutcome.MicDenied

        val recorded = recordPcm() ?: return@withLock MusicRecognitionOutcome.MicUnavailable
        currentCoroutineContext().ensureActive()

        val (signature, durationMs) = withContext(Dispatchers.Default) {
            val shortsAtRecordRate = ShortArray(recorded.size / 2)
            ByteBuffer.wrap(recorded).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(shortsAtRecordRate)
            val resampled = MusicRecognitionResampler.resample(
                input = shortsAtRecordRate,
                inputRate = RECORD_SAMPLE_RATE,
                outputRate = MusicRecognitionSignature.SAMPLE_RATE,
            )
            val durationMs = resampled.size * 1000L / MusicRecognitionSignature.SAMPLE_RATE
            MusicRecognitionSignature.fromPcm16(resampled) to durationMs
        }
        currentCoroutineContext().ensureActive()

        sendForMatch(signature, durationMs)
    }

    @SuppressLint("MissingPermission")
    private suspend fun recordPcm(): ByteArray? = withContext(Dispatchers.IO) {
        val minBuffer = AudioRecord.getMinBufferSize(RECORD_SAMPLE_RATE, RECORD_CHANNEL, RECORD_ENCODING)
        if (minBuffer <= 0) return@withContext null

        val record = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            RECORD_SAMPLE_RATE,
            RECORD_CHANNEL,
            RECORD_ENCODING,
            minBuffer * 2,
        )
        val output = ByteArrayOutputStream()
        try {
            if (record.state != AudioRecord.STATE_INITIALIZED) return@withContext null
            record.startRecording()

            val buffer = ByteArray(minBuffer)
            val deadline = System.currentTimeMillis() + RECORD_DURATION_MS
            while (isActive && System.currentTimeMillis() < deadline) {
                val read = record.read(buffer, 0, buffer.size)
                if (read < 0) break
                output.write(buffer, 0, read)
            }
        } finally {
            runCatching { record.stop() }
            record.release()
        }
        output.toByteArray()
    }

    private suspend fun sendForMatch(signature: String, durationMs: Long): MusicRecognitionOutcome =
        withContext(Dispatchers.IO) {
            val timestamp = System.currentTimeMillis() / 1000
            val url = (ENDPOINT_BASE + "${UUID.randomUUID().toString().uppercase()}/${UUID.randomUUID()}")
                .toHttpUrl()
                .newBuilder()
                .addQueryParameter("sync", "true")
                .addQueryParameter("webv3", "true")
                .addQueryParameter("sampling", "true")
                .addQueryParameter("connected", "")
                .addQueryParameter("shazamapiversion", "v3")
                .addQueryParameter("sharehub", "true")
                .addQueryParameter("video", "v3")
                .build()

            val body = buildMusicRecognitionRequestBody(
                signature = signature,
                sampleDurationMs = durationMs,
                timestampSeconds = timestamp,
                timezone = TimeZone.getDefault().id,
            ).toRequestBody(JSON_MEDIA_TYPE)

            val request = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .header("Content-Language", "en_US")
                .post(body)
                .build()

            try {
                client.newCall(request).execute().use { response ->
                    val code = response.code
                    when {
                        code == 404 -> MusicRecognitionOutcome.NoMatch
                        code == 429 -> MusicRecognitionOutcome.ServiceBusy
                        code in 500..599 -> MusicRecognitionOutcome.ServiceUnavailable
                        !response.isSuccessful -> MusicRecognitionOutcome.Failed
                        else -> {
                            val text = response.body?.string().orEmpty()
                            parseMusicRecognitionResponse(text)
                                ?.let { MusicRecognitionOutcome.Found(it) }
                                ?: MusicRecognitionOutcome.NoMatch
                        }
                    }
                }
            } catch (e: IOException) {
                // Covers unreachable hosts, dropped connections and timeouts.
                MusicRecognitionOutcome.NoNetwork
            }
        }
}

/**
 * Request body. Geolocation is deliberately omitted: the fingerprint and timezone are enough for
 * this call, and inventing coordinates would send false data to the service.
 */
internal fun buildMusicRecognitionRequestBody(
    signature: String,
    sampleDurationMs: Long,
    timestampSeconds: Long,
    timezone: String,
): String = buildJsonObject {
    put("signature", buildJsonObject {
        put("samplems", sampleDurationMs)
        put("timestamp", timestampSeconds)
        put("uri", signature)
    })
    put("timestamp", timestampSeconds)
    put("timezone", timezone)
}.toString()

/**
 * Pulls title, artist and cover from a discovery response. Returns null when the response
 * carries no track, which the caller reports as "no match".
 */
internal fun parseMusicRecognitionResponse(body: String): MusicRecognitionMatch? {
    val root = runCatching { Json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
    val track = root["track"] as? JsonObject ?: return null
    val title = track.stringValue("title") ?: return null
    val artist = track.stringValue("subtitle").orEmpty()
    val images = track["images"] as? JsonObject
    val cover = (images?.stringValue("coverarthq") ?: images?.stringValue("coverart"))
        ?.takeIf { it.startsWith("https://") }
    return MusicRecognitionMatch(title = title, artist = artist, coverUrl = cover)
}

private fun JsonObject.stringValue(key: String): String? =
    (this[key] as? JsonPrimitive)
        ?.contentOrNull
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
