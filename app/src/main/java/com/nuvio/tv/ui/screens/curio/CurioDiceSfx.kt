package com.nuvio.tv.ui.screens.curio

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/**
 * The sounds of Roll the dice: a handful of dice rattling when the roll starts, a quick card-flick tick for every
 * cover that passes the frame, and one soft bell when the reel lands on the pick.
 *
 * The sounds are made here, a few thousand samples each, and written once to the cache as small WAV files, so the app
 * carries no audio files. A [SoundPool] plays them, which keeps the ticks on time and lets them overlap. Every call is
 * best effort: if the sounds cannot be made or played, the roll goes on in silence.
 */
internal class CurioDiceSfx(context: Context) {
    private val pool: SoundPool? = runCatching {
        SoundPool.Builder()
            .setMaxStreams(10)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            .build()
    }.getOrNull()

    private val ready = HashSet<Int>()
    private var rollId = 0
    private var tickId = 0
    private var chimeId = 0

    init {
        pool?.setOnLoadCompleteListener { _, id, status -> if (status == 0) synchronized(ready) { ready += id } }
        runCatching {
            val dir = File(context.cacheDir, "curio_sfx").apply { mkdirs() }
            rollId = load(dir, "roll_v1.wav") { makeRoll() }
            tickId = load(dir, "tick_v1.wav") { makeTick() }
            chimeId = load(dir, "chime_v1.wav") { makeChime() }
        }
    }

    private fun load(dir: File, name: String, make: () -> ShortArray): Int {
        val file = File(dir, name)
        if (!file.exists() || file.length() < 100) writeWav(file, make())
        return pool?.load(file.absolutePath, 1) ?: 0
    }

    private fun isReady(id: Int): Boolean = id != 0 && synchronized(ready) { id in ready }

    /** The dice leaving the hand: a short rattle of clacks that thins out. */
    fun roll() {
        if (isReady(rollId)) runCatching { pool?.play(rollId, 0.85f, 0.85f, 2, 0, 1f) }
    }

    /** One cover passing the frame. The pitch moves a little each time, so a run of them sounds like cards, not a beep. */
    fun tick() {
        if (isReady(tickId)) runCatching { pool?.play(tickId, 0.32f, 0.32f, 1, 0, 0.88f + Random.nextFloat() * 0.28f) }
    }

    /** The reel landing: a soft bell. */
    fun land() {
        if (isReady(chimeId)) runCatching { pool?.play(chimeId, 0.5f, 0.5f, 2, 0, 1f) }
    }

    fun release() {
        runCatching { pool?.release() }
    }

    // ── The sounds ───────────────────────────────────────────────────────────────────────────────────────

    private fun makeRoll(): ShortArray {
        val rnd = Random(7)
        val total = (SAMPLE_RATE * 0.9f).toInt()
        val out = FloatArray(total)
        val clacks = 17
        for (i in 0 until clacks) {
            // The clacks start close together and spread out as the dice settle.
            val at = (SAMPLE_RATE * 0.78f * Math.pow(i / clacks.toDouble(), 1.35)).toInt() + rnd.nextInt(0, 300)
            val amp = (0.95f - 0.4f * i / clacks) * (0.65f + rnd.nextFloat() * 0.35f)
            val knock = 170f + rnd.nextFloat() * 260f
            var prev = 0f
            for (n in 0 until 1000) {
                val index = at + n
                if (index >= total) break
                val noise = rnd.nextFloat() * 2f - 1f
                val high = noise - prev * 0.85f
                prev = noise
                val env = exp(-n / (SAMPLE_RATE * 0.0045f))
                val body = sin(2.0 * PI * knock * n / SAMPLE_RATE).toFloat() * exp(-n / (SAMPLE_RATE * 0.011f))
                out[index] += (high * 0.55f * env + body * 0.9f) * amp
            }
        }
        return normalise(out, 0.8f)
    }

    private fun makeTick(): ShortArray {
        val rnd = Random(11)
        val total = (SAMPLE_RATE * 0.03f).toInt()
        val out = FloatArray(total)
        var prev = 0f
        for (n in 0 until total) {
            val noise = rnd.nextFloat() * 2f - 1f
            val high = noise - prev * 0.9f
            prev = noise
            val click = sin(2.0 * PI * 2300.0 * n / SAMPLE_RATE).toFloat() * exp(-n / (SAMPLE_RATE * 0.0018f))
            out[n] = high * 0.7f * exp(-n / (SAMPLE_RATE * 0.0028f)) + click * 0.45f
        }
        return normalise(out, 0.75f)
    }

    private fun makeChime(): ShortArray {
        val total = (SAMPLE_RATE * 0.9f).toInt()
        val out = FloatArray(total)
        // A bell: a base note with two weaker, faster-fading partials above it.
        val partials = listOf(Triple(880.0, 1.0f, 0.34f), Triple(1318.5, 0.45f, 0.24f), Triple(2349.0, 0.16f, 0.12f))
        for (n in 0 until total) {
            val t = n.toFloat() / SAMPLE_RATE
            val attack = (t / 0.006f).coerceAtMost(1f)
            var sum = 0f
            for ((freq, weight, decay) in partials) {
                sum += sin(2.0 * PI * freq * t).toFloat() * weight * exp(-t / decay)
            }
            out[n] = sum * attack
        }
        return normalise(out, 0.6f)
    }

    private fun normalise(samples: FloatArray, peak: Float): ShortArray {
        val max = samples.maxOfOrNull { kotlin.math.abs(it) }?.takeIf { it > 0f } ?: 1f
        val scale = peak / max
        return ShortArray(samples.size) { (samples[it] * scale * Short.MAX_VALUE).toInt().toShort() }
    }

    private fun writeWav(file: File, pcm: ShortArray) {
        RandomAccessFile(file, "rw").use { out ->
            out.setLength(0)
            val dataBytes = pcm.size * 2
            fun int(value: Int) = out.write(byteArrayOf(value.toByte(), (value shr 8).toByte(), (value shr 16).toByte(), (value shr 24).toByte()))
            fun short(value: Int) = out.write(byteArrayOf(value.toByte(), (value shr 8).toByte()))
            out.writeBytes("RIFF"); int(36 + dataBytes); out.writeBytes("WAVE")
            out.writeBytes("fmt "); int(16); short(1); short(1); int(SAMPLE_RATE); int(SAMPLE_RATE * 2); short(2); short(16)
            out.writeBytes("data"); int(dataBytes)
            val bytes = ByteArray(dataBytes)
            pcm.forEachIndexed { i, s ->
                bytes[i * 2] = s.toInt().toByte()
                bytes[i * 2 + 1] = (s.toInt() shr 8).toByte()
            }
            out.write(bytes)
        }
    }

    private companion object {
        const val SAMPLE_RATE = 22_050
    }
}
