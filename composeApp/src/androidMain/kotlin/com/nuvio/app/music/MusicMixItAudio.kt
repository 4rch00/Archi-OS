@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.nuvio.app.music

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import com.nuvio.app.music.audio.ExclusiveUsbOutput
import com.nuvio.app.music.audio.MusicBitPerfectAudioSink
import java.nio.ByteBuffer
import kotlin.math.min

/**
 * One saved Mix It plan bound to one player's audio path: which side of the transition the song is, and how
 * the song's media time maps onto the sink's own clock ([offsetUs], filled in once it can be known).
 */
internal class MusicMixItAudioSession(
    val plan: MusicMixItPlan,
    val role: MusicMixItRole,
    /** Incoming only: the song position the first audio after the seek stands for. */
    val anchorMediaMs: Long,
    /** Incoming only: the flush count when the session was made; the seek's flush is the next one. */
    val epoch: Int,
) {
    /** Sink clock minus media time, in microseconds; [Long.MIN_VALUE] until known. */
    @Volatile var offsetUs: Long = Long.MIN_VALUE

    /** Incoming only: the window and its settling are over, so the song stays plain from here on. */
    @Volatile var finished: Boolean = false
}

/**
 * The link between the player and one player's effect processor.
 *
 * The processor works on the audio before it reaches the output buffer, a quarter second or more ahead of
 * what is heard, so it cannot follow a wall clock. It reads the media time of every block instead (the
 * [MusicMixItAudioSink] hands it the block's presentation time) and turns that into the transition beat, so
 * every effect lands on the exact audio it belongs to. The player only binds a plan to each side and
 * unbinds it again; everything else happens on the audio thread through volatile reads.
 */
internal class MusicMixItAudioFx {
    val processor = MusicMixItAudioProcessor(this)

    @Volatile var session: MusicMixItAudioSession? = null
        private set

    /** Presentation time of the block the sink is handing over, written by the sink on the audio thread. */
    @Volatile var bufferUs: Long = 0L

    /** Bumped by the processor every time the sink flushes it (a seek, a new item). */
    @Volatile var flushCount: Int = 0
        private set

    /** True while the processor is set up for a format it can render (16-bit or float, mono or stereo). */
    @Volatile var formatReady: Boolean = false
        private set

    @Volatile private var audibleUs: Long = Long.MIN_VALUE
    @Volatile private var audibleAtNs: Long = 0L

    fun noteFlush() {
        flushCount += 1
    }

    fun setFormatReady(ready: Boolean) {
        formatReady = ready
    }

    /** The sink clock, as read by the player's own clock on the audio thread. */
    fun noteAudible(positionUs: Long, nowNs: Long = System.nanoTime()) {
        audibleUs = positionUs
        audibleAtNs = nowNs
    }

    /**
     * Binds [plan] to the song that is playing and about to leave. Needs a fresh reading of the sink clock to
     * tie the song's [positionMs] to it; returns false when there is none (not playing, or the sink has not
     * reported yet), in which case the player tries again on its next tick.
     */
    fun bindOutgoing(plan: MusicMixItPlan, positionMs: Long, speed: Float, nowNs: Long = System.nanoTime()): Boolean {
        val reading = audibleUs
        val age = nowNs - audibleAtNs
        if (reading == Long.MIN_VALUE || age < 0L || age > StaleClockNs) return false
        val ahead = (age / 1_000.0 * speed.coerceIn(0.1f, 4f)).toLong()
        val bound = MusicMixItAudioSession(plan, MusicMixItRole.Outgoing, 0L, flushCount)
        bound.offsetUs = reading + ahead - positionMs * 1_000L
        session = bound
        return true
    }

    /**
     * Binds [plan] to the held song, which the player seeks to [anchorMediaMs] right after. The processor
     * keeps the song silent until that seek's flush arrives (what it was holding before is dropped by the
     * seek anyway), then reads the first block after it as [anchorMediaMs].
     */
    fun bindIncoming(plan: MusicMixItPlan, anchorMediaMs: Long) {
        session = MusicMixItAudioSession(plan, MusicMixItRole.Incoming, anchorMediaMs, flushCount)
    }

    fun clear() {
        session = null
    }

    fun isBoundTo(plan: MusicMixItPlan, role: MusicMixItRole): Boolean {
        val s = session ?: return false
        return s.plan === plan && s.role == role
    }

    /** True when the processor is shaping this side of [plan] right now, so the player must not also fade it. */
    fun isRenderingFor(plan: MusicMixItPlan, role: MusicMixItRole): Boolean {
        val s = session ?: return false
        return s.plan === plan && s.role == role && formatReady && s.offsetUs != Long.MIN_VALUE
    }

    private companion object {
        const val StaleClockNs = 300_000_000L
    }
}

/**
 * Renders every Mix It effect on the PCM of one player. It sits in the sink's processor chain, ahead of the
 * speed change, so it works in song time. Outside a transition window it copies the audio byte for byte;
 * inside, it converts to float, runs [MixItFxRack] over the block at the beat the block belongs to, and
 * converts back. Nothing on the audio thread allocates, locks or logs.
 */
internal class MusicMixItAudioProcessor(private val fx: MusicMixItAudioFx) : BaseAudioProcessor() {
    private var sampleRate = 0
    private var channels = 0
    private var isFloat = false
    private var frameBytes = 4
    private var rack: MixItFxRack? = null
    private val scratch = FloatArray(ChunkFrames * 2)
    private val zeros = ByteArray(ZeroChunk)

    private var activeSession: MusicMixItAudioSession? = null
    private var plan: MusicMixItPlan? = null
    private var role = MusicMixItRole.Outgoing
    private var startBeat = 0.0
    private var lastBeat = 0.0
    private var beatPerFrame = 0.0
    private var beatFrames = 1f
    private var processing = false
    private var rackDirty = false
    private var eosQueued = false
    private var tailRemaining = 0L

    private val source = MixItParamSource { beat, out -> plan?.effectState(role, beat, out) ?: 0f }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val encoding = inputAudioFormat.encoding
        val supported = (encoding == C.ENCODING_PCM_16BIT || encoding == C.ENCODING_PCM_FLOAT) &&
            inputAudioFormat.channelCount in 1..2 &&
            inputAudioFormat.sampleRate in 8_000..192_000
        if (!supported) {
            rack = null
            fx.setFormatReady(false)
            return AudioProcessor.AudioFormat.NOT_SET
        }
        val rateChanged = sampleRate != inputAudioFormat.sampleRate || channels != inputAudioFormat.channelCount
        sampleRate = inputAudioFormat.sampleRate
        channels = inputAudioFormat.channelCount
        isFloat = encoding == C.ENCODING_PCM_FLOAT
        frameBytes = channels * if (isFloat) 4 else 2
        if (rack == null || rateChanged) {
            rack = MixItFxRack(sampleRate, channels)
            rackDirty = false
        }
        fx.setFormatReady(true)
        return inputAudioFormat
    }

    override fun onFlush() {
        eosQueued = false
        tailRemaining = 0L
        processing = false
        fx.noteFlush()
        // a seek or a new item: nothing of the old audio may ring on into the new position
        if (rackDirty) {
            rack?.reset()
            rackDirty = false
        }
    }

    override fun onReset() {
        rack = null
        sampleRate = 0
        channels = 0
        processing = false
        rackDirty = false
        eosQueued = false
        tailRemaining = 0L
        fx.setFormatReady(false)
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining <= 0) return
        val active = rack
        val mode = if (active == null) ModePass else decide(remaining / frameBytes)
        val output = replaceOutputBuffer(remaining)
        when {
            mode == ModeProcess && active != null -> render(active, inputBuffer, output)
            mode == ModeSilence -> {
                inputBuffer.position(inputBuffer.limit())
                writeZeros(output, remaining)
            }
            else -> output.put(inputBuffer)
        }
        output.flip()
    }

    override fun onQueueEndOfStream() {
        eosQueued = true
        val current = plan
        val s = activeSession
        if (rack != null && current != null && s != null && s.role == MusicMixItRole.Outgoing && processing && lastBeat > 0.0) {
            // the song ran out inside the window: keep the echo and reverb tails going to their natural end
            val left = ((current.effectEndBeat(role) - lastBeat) * beatFrames).toLong()
            tailRemaining = left.coerceIn(0L, MaxTailSeconds.toLong() * sampleRate)
        }
    }

    override fun getOutput(): ByteBuffer {
        if (eosQueued && tailRemaining > 0L && !hasPendingOutput()) emitTail()
        return super.getOutput()
    }

    override fun isEnded(): Boolean = super.isEnded() && tailRemaining <= 0L

    /** Chooses what to do with a block of [frames]: copy it, silence it, or run the effects over it. */
    private fun decide(frames: Int): Int {
        val session = fx.session
        if (session !== activeSession) {
            activeSession = session
            if (rackDirty) {
                rack?.reset()
                rackDirty = false
            }
            processing = false
        }
        if (session == null) return ModePass
        val side = session.role
        var offsetUs = session.offsetUs
        val presentationUs = fx.bufferUs
        if (offsetUs == Long.MIN_VALUE) {
            if (side == MusicMixItRole.Incoming && fx.flushCount > session.epoch) {
                // the first block after the seek is where the song was sent
                offsetUs = presentationUs - session.anchorMediaMs * 1_000L
                session.offsetUs = offsetUs
            } else {
                return if (side == MusicMixItRole.Incoming) ModeSilence else ModePass
            }
        }
        val bound = session.plan
        val beatMs = bound.beatMsFor(side)
        val mediaMs = (presentationUs - offsetUs) / 1_000.0
        val first = bound.beatAtMediaMs(side, mediaMs)
        if (!first.isFinite()) return ModePass
        val perFrame = 1_000.0 / (sampleRate * beatMs)
        val last = first + frames * perFrame
        val finish = bound.effectEndBeat(side).toDouble()
        if (side == MusicMixItRole.Outgoing) {
            if (last <= 0.0) return ModePass
            if (first >= finish) return ModeSilence
        } else {
            // once the incoming song is through its window it stays plain, even if the listener seeks back
            if (session.finished || first >= finish) {
                session.finished = true
                return ModePass
            }
            // a seek back to before the window leaves the song as it is
            if (first < -0.25) return ModePass
        }
        plan = bound
        role = side
        startBeat = first
        beatPerFrame = perFrame
        beatFrames = (beatMs * sampleRate / 1_000.0).toFloat()
        lastBeat = last
        processing = true
        rackDirty = true
        return ModeProcess
    }

    private fun render(rack: MixItFxRack, input: ByteBuffer, output: ByteBuffer) {
        val limit = input.limit()
        val frames = (limit - input.position()) / frameBytes
        var pos = input.position()
        var done = 0
        var beat = startBeat
        while (done < frames) {
            val n = min(ChunkFrames, frames - done)
            val samples = n * channels
            readSamples(input, pos, samples)
            rack.process(scratch, n, beat, beatPerFrame, beatFrames, source)
            writeSamples(output, samples)
            beat += n * beatPerFrame
            pos += n * frameBytes
            done += n
        }
        // a stray partial frame at the end, if the decoder ever hands one over, is passed on as it is
        while (pos < limit) {
            output.put(input.get(pos))
            pos++
        }
        input.position(limit)
    }

    private fun emitTail() {
        val active = rack ?: run {
            tailRemaining = 0L
            return
        }
        val n = min(ChunkFrames.toLong(), tailRemaining).toInt()
        val samples = n * channels
        scratch.fill(0f, 0, samples)
        active.process(scratch, n, lastBeat, beatPerFrame, beatFrames, source)
        lastBeat += n * beatPerFrame
        tailRemaining -= n
        val output = replaceOutputBuffer(n * frameBytes)
        writeSamples(output, samples)
        output.flip()
    }

    private fun readSamples(input: ByteBuffer, start: Int, samples: Int) {
        if (isFloat) {
            for (i in 0 until samples) {
                val o = start + i * 4
                val bits = (input.get(o).toInt() and 0xFF) or
                    ((input.get(o + 1).toInt() and 0xFF) shl 8) or
                    ((input.get(o + 2).toInt() and 0xFF) shl 16) or
                    (input.get(o + 3).toInt() shl 24)
                scratch[i] = Float.fromBits(bits)
            }
        } else {
            for (i in 0 until samples) {
                val o = start + i * 2
                val v = (input.get(o + 1).toInt() shl 8) or (input.get(o).toInt() and 0xFF)
                scratch[i] = v / 32_768f
            }
        }
    }

    private fun writeSamples(output: ByteBuffer, samples: Int) {
        if (isFloat) {
            for (i in 0 until samples) {
                val bits = scratch[i].toRawBits()
                output.put(bits.toByte())
                output.put((bits shr 8).toByte())
                output.put((bits shr 16).toByte())
                output.put((bits shr 24).toByte())
            }
        } else {
            for (i in 0 until samples) {
                val v = Math.round(scratch[i] * 32_768f).coerceIn(-32_768, 32_767)
                output.put(v.toByte())
                output.put((v shr 8).toByte())
            }
        }
    }

    private fun writeZeros(output: ByteBuffer, bytes: Int) {
        var left = bytes
        while (left > 0) {
            val c = min(left, zeros.size)
            output.put(zeros, 0, c)
            left -= c
        }
    }

    private companion object {
        const val ChunkFrames = 1_024
        const val ZeroChunk = 4_096
        const val MaxTailSeconds = 12
        const val ModePass = 0
        const val ModeSilence = 1
        const val ModeProcess = 2
    }
}

/**
 * Wraps the sink so the processor can see two things the audio chain does not carry: the presentation time
 * of the block being processed, and the sink's own playback clock (used once to tie a song's position to it).
 */
internal class MusicMixItAudioSink(
    sink: AudioSink,
    private val fx: MusicMixItAudioFx,
) : ForwardingAudioSink(sink) {
    override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
        fx.bufferUs = presentationTimeUs
        return super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
    }

    override fun getCurrentPositionUs(sourceEnded: Boolean): Long {
        val position = super.getCurrentPositionUs(sourceEnded)
        if (position != AudioSink.CURRENT_POSITION_NOT_SET) fx.noteAudible(position)
        return position
    }
}

/**
 * The renderers every music player is built with: the normal sink with the Mix It processor in its chain,
 * wrapped for the optional direct USB path. With USB direct output the audio never goes through the
 * processor, and the player does not start a Mix It blend then.
 */
internal class MusicMixItRenderersFactory(
    context: Context,
    private val usbOutput: ExclusiveUsbOutput?,
    private val fx: MusicMixItAudioFx,
) : DefaultRenderersFactory(context) {
    override fun buildAudioSink(
        context: Context,
        enableFloatOutput: Boolean,
        enableAudioTrackPlaybackParams: Boolean,
    ): AudioSink? {
        val normal = DefaultAudioSink.Builder(context)
            .setEnableFloatOutput(enableFloatOutput)
            .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
            .setAudioProcessorChain(DefaultAudioSink.DefaultAudioProcessorChain(fx.processor, musicRoomProcessor()))
            .build()
        val routed: AudioSink = if (usbOutput == null) normal else MusicBitPerfectAudioSink(normal, usbOutput)
        return MusicMixItAudioSink(routed, fx)
    }
}
