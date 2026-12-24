@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.nuvio.app.music

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import java.nio.ByteBuffer
import kotlin.math.abs

/**
 * Puts the music in a hall while [wanted] says so, and passes it on untouched otherwise. It fades in and out over a
 * moment, so switching it during a song makes no click.
 */
internal class MusicRoomProcessor(private val wanted: () -> Boolean) : BaseAudioProcessor() {
    private var room: MixItReverb? = null
    private var roomRate = 0
    private var channels = 0
    private var isFloat = false
    private var amount = 0f
    private var glide = 0f

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val encoding = inputAudioFormat.encoding
        val supported = (encoding == C.ENCODING_PCM_16BIT || encoding == C.ENCODING_PCM_FLOAT) &&
            inputAudioFormat.channelCount in 1..2 &&
            inputAudioFormat.sampleRate in 8_000..192_000
        return if (supported) inputAudioFormat else AudioProcessor.AudioFormat.NOT_SET
    }

    override fun onFlush() {
        // the format set by onConfigure takes effect here, once the audio before it has been played out
        channels = inputAudioFormat.channelCount
        isFloat = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        if (roomRate != inputAudioFormat.sampleRate) {
            room = null
            roomRate = inputAudioFormat.sampleRate
        }
        if (roomRate > 0) glide = 1f / (roomRate * GlideSeconds)
        // nothing of the old place in the song may ring on into the new one
        room?.reset()
        amount = if (wanted()) 1f else 0f
    }

    override fun onReset() {
        room = null
        roomRate = 0
        amount = 0f
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val bytes = inputBuffer.remaining()
        if (bytes == 0) return
        val output = replaceOutputBuffer(bytes)
        val on = wanted()
        if (!on && amount == 0f) {
            output.put(inputBuffer)
            output.flip()
            return
        }
        val hall = room ?: MixItReverb(roomRate).also {
            it.setRoom(HallSize, 0f)
            room = it
        }
        val target = if (on) 1f else 0f
        val frames = bytes / (channels * if (isFloat) 4 else 2)
        repeat(frames) {
            val left = read(inputBuffer)
            val right = if (channels == 2) read(inputBuffer) else left
            amount = if (abs(target - amount) <= glide) target else if (target > amount) amount + glide else amount - glide
            hall.process((left + right) * 0.5f)
            val dry = 1f - amount * (1f - DryLevel)
            val wet = amount * WetLevel
            if (channels == 2) {
                write(output, left * dry + hall.outL * wet)
                write(output, right * dry + hall.outR * wet)
            } else {
                write(output, left * dry + (hall.outL + hall.outR) * 0.5f * wet)
            }
        }
        // a stray partial frame, if a decoder ever hands one over, goes on as it is
        while (inputBuffer.hasRemaining()) output.put(inputBuffer.get())
        output.flip()
        if (!on && amount == 0f) hall.reset()
    }

    private fun read(input: ByteBuffer): Float = if (isFloat) input.getFloat() else input.getShort() / 32_768f

    private fun write(output: ByteBuffer, value: Float) {
        if (isFloat) {
            output.putFloat(value)
        } else {
            output.putShort(Math.round(value * 32_768f).coerceIn(-32_768, 32_767).toShort())
        }
    }

    private companion object {
        const val HallSize = 0.88f
        const val DryLevel = 0.82f
        const val WetLevel = 0.4f
        const val GlideSeconds = 0.12f
    }
}

internal fun musicRoomProcessor(): MusicRoomProcessor = MusicRoomProcessor { MusicSettings.speedSound.value.reverb }

/** The full screen video has a player of its own, so it needs the same room to sound like the rest of Music. */
internal class MusicRoomRenderersFactory(context: Context) : DefaultRenderersFactory(context) {
    override fun buildAudioSink(
        context: Context,
        enableFloatOutput: Boolean,
        enableAudioTrackPlaybackParams: Boolean,
    ): AudioSink = DefaultAudioSink.Builder(context)
        .setEnableFloatOutput(enableFloatOutput)
        .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
        .setAudioProcessorChain(DefaultAudioSink.DefaultAudioProcessorChain(musicRoomProcessor()))
        .build()
}
