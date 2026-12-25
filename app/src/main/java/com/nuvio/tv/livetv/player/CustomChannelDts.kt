package com.nuvio.tv.livetv.player

import android.os.Handler
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.decoder.ffmpeg.FfmpegAudioRenderer
import androidx.media3.exoplayer.ForwardingRenderer
import androidx.media3.exoplayer.RendererCapabilities
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink

/** Only the custom 24/7 player may claim this renderer, and only for clear DTS audio.
 * Media3 checks capabilities on its playback thread. A tune publishes the policy before
 * preparing the source. Never change the layout of the shared, general FFmpeg renderer.
 */
@UnstableApi
internal class CustomChannelDtsRenderer(
    handler: Handler,
    listener: AudioRendererEventListener,
    sink: AudioSink,
    policy: () -> CustomDtsMode
) : ForwardingRenderer(
    FfmpegAudioRenderer(handler, listener, sink).apply {
        setAudioOutputChannels("stereo", 2)
        setDownmixNormalizationEnabled(true)
    }
) {
    private val decoder = super.getCapabilities()
    private val gated = object : RendererCapabilities by decoder {
        override fun supportsFormat(format: Format): Int {
            val mode = policy()
            if (mode == CustomDtsMode.OFF || !isCustomDtsMime(format.sampleMimeType) ||
                format.cryptoType != C.CRYPTO_TYPE_NONE || format.drmInitData != null ||
                (mode == CustomDtsMode.AUTO && sink.supportsFormat(format))
            ) {
                return RendererCapabilities.create(C.FORMAT_UNSUPPORTED_TYPE)
            }
            // The native library and output must both support the downmix. If they don't,
            // leave the normal platform decoder and alternate tracks available.
            return decoder.supportsFormat(format)
        }
    }

    override fun getCapabilities(): RendererCapabilities = gated
}

internal enum class CustomDtsMode { OFF, AUTO, PCM }

internal fun isCustomDtsMime(mime: String?): Boolean =
    mime == MimeTypes.AUDIO_DTS || mime == MimeTypes.AUDIO_DTS_HD
