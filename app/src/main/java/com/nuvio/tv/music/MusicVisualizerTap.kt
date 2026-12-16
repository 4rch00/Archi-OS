package com.nuvio.tv.music

import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The level of each band of the song that is playing, for the Now Playing visualizer. The numbers
 * come from [MusicSpectrumProcessor], which reads the decoded audio inside the player, so they do
 * not depend on the device allowing an audio tap or on the microphone permission. While nothing
 * is published the visualizer shows its ambient animation.
 */
object MusicVisualizerTap {
    const val BARS = 30

    /** Analysis only runs while the visualizer is on screen; off saves the CPU. */
    @Volatile
    internal var analysisEnabled: Boolean = false

    private val _levels = MutableStateFlow<FloatArray?>(null)
    val levels: StateFlow<FloatArray?> = _levels.asStateFlow()

    internal fun publish(levels: FloatArray?) {
        _levels.value = levels
    }
}

/**
 * Passes the audio through untouched while measuring it: every ~40 ms it takes the last 1024
 * samples, runs an FFT and folds the result into [MusicVisualizerTap.BARS] bands spaced the way
 * hearing is (more room for the bass).
 */
@UnstableApi
internal class MusicSpectrumProcessor : BaseAudioProcessor() {
    // The audio thread only copies samples; the maths runs on its own low-priority thread so the
    // sound and the screen never wait for it.
    private val window = FloatArray(SIZE)
    private val snapshot = FloatArray(SIZE)
    private var filled = 0
    private var channels = 2
    private var sampleRate = 44_100
    private var lastRun = 0L
    private val busy = AtomicBoolean(false)
    private val worker = HandlerThread("MusicSpectrum", Process.THREAD_PRIORITY_BACKGROUND).apply { start() }
    private val handler = Handler(worker.looper)

    // Worker-thread state.
    private var smoothed = FloatArray(MusicVisualizerTap.BARS)
    private var loggedFirst = false
    private val hann = FloatArray(SIZE) { (0.5 - 0.5 * cos(2.0 * PI * it / (SIZE - 1))).toFloat() }
    private val cosTable = FloatArray(SIZE / 2) { cos(-2.0 * PI * it / SIZE).toFloat() }
    private val sinTable = FloatArray(SIZE / 2) { sin(-2.0 * PI * it / SIZE).toFloat() }
    private val re = FloatArray(SIZE)
    private val im = FloatArray(SIZE)
    private var bandFrom = IntArray(MusicVisualizerTap.BARS)
    private var bandTo = IntArray(MusicVisualizerTap.BARS)
    private var bandRate = 0

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT && inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        channels = inputAudioFormat.channelCount.coerceAtLeast(1)
        sampleRate = inputAudioFormat.sampleRate.coerceAtLeast(8_000)
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val size = inputBuffer.remaining()
        if (size == 0) return
        if (!MusicVisualizerTap.analysisEnabled) {
            val passthrough = replaceOutputBuffer(size)
            passthrough.put(inputBuffer)
            passthrough.flip()
            return
        }
        val isFloat = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        val analysis = inputBuffer.duplicate().order(ByteOrder.nativeOrder())
        val frameBytes = channels * if (isFloat) 4 else 2
        // One sample in two is plenty for a picture of the spectrum, and halves the copying.
        var skip = false
        while (analysis.remaining() >= frameBytes) {
            if (skip) {
                analysis.position(analysis.position() + frameBytes)
                skip = false
                continue
            }
            skip = true
            var sum = 0f
            for (c in 0 until channels) {
                sum += if (isFloat) analysis.float else analysis.short / 32768f
            }
            window[filled % SIZE] = sum / channels
            filled++
            // Keep the counter small without moving where the ring starts.
            if (filled > 1_000_000_000) filled -= SIZE * 500_000
        }
        val output = replaceOutputBuffer(size)
        output.put(inputBuffer)
        output.flip()
        val now = SystemClock.elapsedRealtime()
        if (filled >= SIZE && now - lastRun >= 50L && busy.compareAndSet(false, true)) {
            lastRun = now
            // The ring holds the newest SIZE samples; unroll it oldest-first for the worker.
            val start = filled % SIZE
            for (i in 0 until SIZE) snapshot[i] = window[(start + i) % SIZE]
            val rate = sampleRate / 2 // every other sample was kept
            handler.post {
                try {
                    measure(rate)
                } finally {
                    busy.set(false)
                }
            }
        }
    }

    private fun layoutBands(rate: Int) {
        if (rate == bandRate) return
        bandRate = rate
        val bins = SIZE / 2
        val hertzPerBin = rate.toFloat() / SIZE
        val top = 12_000f.coerceAtMost(rate / 2f)
        val low = 40f
        for (i in 0 until MusicVisualizerTap.BARS) {
            bandFrom[i] = (low * (top / low).pow(i.toFloat() / MusicVisualizerTap.BARS) / hertzPerBin)
                .toInt().coerceIn(1, bins - 1)
            bandTo[i] = (low * (top / low).pow((i + 1).toFloat() / MusicVisualizerTap.BARS) / hertzPerBin)
                .toInt().coerceIn(bandFrom[i] + 1, bins)
        }
    }

    private fun measure(rate: Int) {
        layoutBands(rate)
        for (i in 0 until SIZE) {
            re[i] = snapshot[i] * hann[i]
            im[i] = 0f
        }
        fft()
        val out = FloatArray(MusicVisualizerTap.BARS)
        for (i in out.indices) {
            var peak = 0f
            for (k in bandFrom[i] until bandTo[i]) peak = max(peak, re[k] * re[k] + im[k] * im[k])
            // 1.0 is a full-scale sine; the high bands get a small lift because music falls off.
            val db = 10f * log10(peak / ((SIZE / 4f) * (SIZE / 4f)) + 1e-12f) + i * 0.35f
            val level = ((db + 62f) / 56f).coerceIn(0f, 1f)
            // Rise at once, fall slowly, so the bars do not flicker.
            smoothed[i] = max(level, smoothed[i] * 0.78f)
            out[i] = smoothed[i]
        }
        if (!loggedFirst) {
            loggedFirst = true
            Log.i("MusicVisualizer", "reading the player audio: $rate Hz, peak ${out.maxOrNull()}")
        }
        MusicVisualizerTap.publish(out)
    }

    /** In-place radix-2 FFT over [re] and [im], with the twiddle factors precomputed. */
    private fun fft() {
        val n = SIZE
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val half = len / 2
            val step = n / len
            var i = 0
            while (i < n) {
                for (k in 0 until half) {
                    val cr = cosTable[k * step]
                    val ci = sinTable[k * step]
                    val a = i + k
                    val b = a + half
                    val xr = re[b] * cr - im[b] * ci
                    val xi = re[b] * ci + im[b] * cr
                    re[b] = re[a] - xr
                    im[b] = im[a] - xi
                    re[a] += xr
                    im[a] += xi
                }
                i += len
            }
            len = len shl 1
        }
    }

    override fun onFlush() {
        filled = 0
        handler.post {
            smoothed = FloatArray(MusicVisualizerTap.BARS)
            MusicVisualizerTap.publish(null)
        }
    }

    override fun onReset() {
        onFlush()
        loggedFirst = false
    }

    private companion object {
        const val SIZE = 1024
    }
}
