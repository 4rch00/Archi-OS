package com.nuvio.app.music

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import androidx.media3.common.C
import com.nuvio.app.music.audio.MusicBitPerfectUsb

/*
 * The Stream Info screen's model. The stage layout (source, stream, processing, output) follows
 * the signal path idea in Mochy Music (https://github.com/realidkroo/Mochy-Music), GPL-3.0.
 */

/** The container or transport the player received the stream in. */
enum class MusicStreamContainer { MP4, WEBM, FLAC, WAV, MP3, OGG, DASH, HLS }

/** The kind of output the song is sent to. */
enum class MusicOutputType { HDMI, USB, WIRED, DOCK, BLUETOOTH, BUILT_IN, OTHER }

/** What the equalizer does to this song right now. */
enum class MusicEqualizerState { OFF, ON, UNAVAILABLE, BYPASSED_USB }

/** Peak level per channel, linear 0f..1f. A player hook supplies these; see the screen. */
data class MusicPeakLevels(val left: Float, val right: Float)

/**
 * Everything the Stream Info screen shows for the song playing now. Null means the value is not
 * known, which the screen shows as "Not reported".
 */
data class MusicStreamInfo(
    /** True when a song is loaded in the player. */
    val playing: Boolean,
    /** The provider that served the stream (YouTube, an addon name, ...); null on this device. */
    val providerName: String?,
    /** Host name of the stream URL. Never the full URL: it carries signed query tokens. */
    val streamHost: String?,
    /** True when the stream is a manifest this app serves over loopback. */
    val servedLocally: Boolean,
    val container: MusicStreamContainer?,
    val codec: String?,
    val lossless: Boolean?,
    val bitrateKbps: Int?,
    val sampleRateHz: Int?,
    val bitDepth: Int?,
    val channelCount: Int?,
    /** Bitrate ceiling applied to the track; null when the source keeps its own quality. */
    val qualityCapKbps: Int?,
    val equalizerState: MusicEqualizerState,
    val equalizerPreset: MusicEqualizerPreset,
    /** Seconds of fade between tracks; zero means gapless. */
    val crossfadeSeconds: Int,
    val skipSilence: Boolean,
    val playbackSpeed: Float,
    /** System music volume as a percentage of its maximum. */
    val systemVolumePercent: Int?,
    val bitPerfect: Boolean,
    val usbExclusive: Boolean,
    val usbDeviceName: String?,
    /** Product name of the output Android routes to, when it reports one. */
    val outputName: String?,
    val outputType: MusicOutputType?,
    /** Sample rate the output device runs at, as Android reports it. */
    val deviceSampleRateHz: Int?,
    /** Length of one output buffer in milliseconds, from the device's native frame size. */
    val outputBufferMs: Int?,
    val losslessOutputCapable: Boolean,
)

/**
 * Builds [MusicStreamInfo] from the player state, the resolved stream and the audio settings.
 *
 * [stream] is the entry [MusicStreamResolver.cached] holds for the current song; it is null once
 * that link has expired, and the container, host and provider then fall back to the player's
 * own values. [bitDepth] overrides the depth the player reported ([MusicPlayer.State.audioBitDepth]).
 */
fun buildMusicStreamInfo(
    context: Context,
    playback: MusicPlayer.State,
    stream: ResolvedMusicStream?,
    bitDepth: Int? = null,
): MusicStreamInfo {
    val song = playback.song
    val videoId = song?.videoId.orEmpty()
    val isLocal = song != null && (song.localUri != null || videoId.startsWith("local:"))
    val bypassesQualityCap = song != null && (
        isLocal ||
            stream?.sourceName != null ||
            MusicAddonRegistry.isAddonTrack(videoId) ||
            videoId.startsWith("webdav:") ||
            videoId.startsWith("navidrome:")
        )

    val url = stream?.url
    val host = url?.let { runCatching { Uri.parse(it).host }.getOrNull() }
    val servedLocally = host != null && host in LOOPBACK_HOSTS
    val streamHost = host?.takeUnless { servedLocally }

    val codecName = playback.audioCodec?.takeIf { it.isNotBlank() }
    val mime = stream?.mimeType?.substringBefore(';')?.trim()?.lowercase()

    val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    val output = audio?.let(::preferredOutput)
    val usb = MusicBitPerfectUsb.state.value
    val equalizerPreset = MusicSettings.equalizerPreset.value
    val equalizerAvailable = MusicEqualizer.available.value

    val equalizerState = when {
        usb.active -> MusicEqualizerState.BYPASSED_USB
        equalizerPreset == MusicEqualizerPreset.OFF -> MusicEqualizerState.OFF
        equalizerAvailable -> MusicEqualizerState.ON
        else -> MusicEqualizerState.UNAVAILABLE
    }

    val frames = audio?.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)?.toIntOrNull()
    val nativeRate = audio?.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull()
    val bufferMs = if (frames != null && nativeRate != null && frames > 0 && nativeRate > 0) {
        frames * 1000 / nativeRate
    } else {
        null
    }

    val volumePercent = audio?.let {
        val max = it.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        if (max > 0) it.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / max else null
    }

    return MusicStreamInfo(
        playing = song != null,
        providerName = (playback.playbackSource ?: stream?.sourceName)?.takeUnless { isLocal },
        streamHost = streamHost,
        servedLocally = servedLocally,
        container = containerOf(mime, codecName),
        codec = friendlyCodec(codecName),
        lossless = losslessOf(codecName, mime),
        bitrateKbps = playback.audioBitrate?.let { it / 1000 },
        sampleRateHz = playback.audioSampleRateHz,
        bitDepth = bitDepth ?: playback.audioBitDepth,
        channelCount = playback.audioChannelCount,
        qualityCapKbps = if (bypassesQualityCap) null else MusicSettings.audioQuality.value.maxKbps,
        equalizerState = equalizerState,
        equalizerPreset = equalizerPreset,
        crossfadeSeconds = MusicSettings.crossfadeSeconds.value,
        skipSilence = MusicSettings.skipSilence.value,
        playbackSpeed = MusicSettings.playbackSpeed.value,
        systemVolumePercent = volumePercent,
        bitPerfect = usb.bitPerfect,
        usbExclusive = usb.active,
        usbDeviceName = usb.deviceName?.takeIf { it.isNotBlank() },
        outputName = if (usb.active) usb.deviceName ?: output?.name else output?.name,
        outputType = if (usb.active) MusicOutputType.USB else output?.type,
        deviceSampleRateHz = nativeRate,
        outputBufferMs = bufferMs,
        losslessOutputCapable = MusicLosslessOutput.capable,
    )
}

// ---- sources the current song can be played from ----

/** One source the current song can be played from, as Stream Info lists it under "Try another source". */
data class MusicStreamProvider(val id: String, val label: String)

/** The ids [MusicStreamProvider] uses. An addon's id carries its configuration id after the prefix. */
internal object MusicProviderIds {
    const val YOUTUBE = "youtube"
    const val MONOCHROME = "monochrome"
    const val YOUTUBE_LABEL = "YouTube"
    const val MONOCHROME_LABEL = "Monochrome"
    private const val ADDON_PREFIX = "addon:"

    fun addon(configId: String): String = ADDON_PREFIX + configId

    /** The addon configuration id inside a provider id, or null when it is not an addon's. */
    fun addonConfigId(providerId: String): String? =
        providerId.takeIf { it.startsWith(ADDON_PREFIX) }?.removePrefix(ADDON_PREFIX)?.takeIf { it.isNotEmpty() }
}

/** What the provider list needs to know about one addon. */
internal data class ProviderAddon(
    val id: String,
    val name: String,
    val enabled: Boolean,
    val requiresLossless: Boolean,
)

/**
 * The sources a song can be switched between, in the order they are tried by default: YouTube, then the
 * lossless source, then the listener's addons. A song that did not come from YouTube (a local file, a
 * WebDAV or Navidrome track, a song from an addon) has no alternatives and gets an empty list, and so does a
 * song with only one possible source, since there is nothing to switch to.
 */
internal fun streamProviderOptions(
    videoId: String,
    isVideo: Boolean,
    isLocal: Boolean,
    monochromeOn: Boolean,
    dataSaverActive: Boolean,
    addons: List<ProviderAddon>,
): List<MusicStreamProvider> {
    val fromElsewhere = isLocal ||
        videoId.startsWith("local:") ||
        videoId.startsWith("webdav:") ||
        videoId.startsWith("navidrome:") ||
        videoId.startsWith(MusicAddonRegistry.TRACK_PREFIX)
    if (fromElsewhere) return emptyList()
    val options = buildList {
        add(MusicStreamProvider(MusicProviderIds.YOUTUBE, MusicProviderIds.YOUTUBE_LABEL))
        // a lossless file is far larger than the Low tier, which Data saver holds streaming to. Offered for a music
        // video too: it is the listener's own choice here, and the song is looked up by its title and artist.
        if (monochromeOn && !dataSaverActive) {
            add(MusicStreamProvider(MusicProviderIds.MONOCHROME, MusicProviderIds.MONOCHROME_LABEL))
        }
        // Every addon the listener turned on is listed, whatever the output is right now: one that asks for a
        // lossless output is still the listener's own pick, and a song it has nothing for says so when it plays.
        addons
            .filter { it.enabled }
            .forEach { add(MusicStreamProvider(MusicProviderIds.addon(it.id), it.name)) }
    }
    return if (options.size >= 2) options else emptyList()
}

/** The option the song is playing from now: the one whose name is the source the player reports. */
internal fun activeProviderId(playbackSource: String?, options: List<MusicStreamProvider>): String? {
    val source = playbackSource?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return options.firstOrNull { it.label.equals(source, ignoreCase = true) }?.id
}

/**
 * The row the list marks as chosen: the source the listener picked, kept marked even when it had nothing for this
 * song and the usual source played; otherwise the one the song is playing from.
 */
internal fun shownProviderId(picked: String?, playbackSource: String?, options: List<MusicStreamProvider>): String? =
    picked?.takeIf { id -> options.any { it.id == id } } ?: activeProviderId(playbackSource, options)

/** Whether a remembered pick can be tried now. */
internal enum class PickState {
    /** Try it. */
    READY,

    /** Keep the pick, but play from the usual source for now: the source is switched off, or Data saver is on. */
    PAUSED,

    /** The source is gone (an addon that was removed); forget the pick. */
    GONE,
}

internal fun pickState(
    providerId: String,
    monochromeOn: Boolean,
    dataSaverActive: Boolean,
    addons: List<ProviderAddon>,
): PickState = when {
    providerId == MusicProviderIds.YOUTUBE -> PickState.READY
    providerId == MusicProviderIds.MONOCHROME -> if (!monochromeOn || dataSaverActive) PickState.PAUSED else PickState.READY
    else -> {
        val addon = MusicProviderIds.addonConfigId(providerId)?.let { id -> addons.firstOrNull { it.id == id } }
        when {
            addon == null -> PickState.GONE
            !addon.enabled -> PickState.PAUSED
            else -> PickState.READY
        }
    }
}

/**
 * A picked source that had nothing for [videoId]; [lossless] is true when that source is one for lossless files.
 * [fallbackLabel] names the source the song played from instead, when another lossless source had it.
 */
internal data class SourceMiss(
    val videoId: String,
    val providerId: String,
    val label: String,
    val lossless: Boolean,
    val fallbackLabel: String? = null,
)

/**
 * The sources to try for a song, in order, when [picked] is the listener's choice: the pick first, then the other
 * lossless sources they have (Monochrome, when it can be used, and addons made for lossless files). YouTube is the
 * last stop and is not listed; a song none of these has plays from it.
 */
internal fun pickChain(picked: String, monochromeUsable: Boolean, addons: List<ProviderAddon>): List<String> {
    if (picked == MusicProviderIds.YOUTUBE) return listOf(picked)
    val others = buildList {
        if (monochromeUsable) add(MusicProviderIds.MONOCHROME)
        addons.filter { it.enabled && it.requiresLossless }.forEach { add(MusicProviderIds.addon(it.id)) }
    }
    return (listOf(picked) + others).distinct()
}

/** The source the listener picked for one song. It applies to that song only. */
internal class ForcedProvider(val videoId: String, val providerId: String) {
    fun appliesTo(otherVideoId: String): Boolean = otherVideoId == videoId
}

/** The provider to use for [videoId]: the forced one when it was picked for this very song, else null. */
internal fun forcedProviderFor(forced: ForcedProvider?, videoId: String): String? =
    forced?.takeIf { it.appliesTo(videoId) }?.providerId

/**
 * The source to try for [videoId]: the one picked for this very song, else the one the listener last picked for any
 * song, which stays until they pick another. Null when nothing was ever picked.
 */
internal fun pickedProviderFor(forced: ForcedProvider?, sticky: String?, videoId: String): String? =
    forcedProviderFor(forced, videoId) ?: sticky?.takeIf { it.isNotBlank() }

/** True when a forced choice should be dropped because the song it was picked for is no longer the one in play. */
internal fun forcedProviderIsStale(forced: ForcedProvider?, playingVideoId: String): Boolean =
    forced != null && !forced.appliesTo(playingVideoId)

// ---- bit depth ----

private val LOSSY_AUDIO_MIMES = setOf(
    "audio/mp4a-latm", "audio/mpeg", "audio/mpeg-l1", "audio/mpeg-l2", "audio/opus", "audio/vorbis",
    "audio/ac3", "audio/eac3", "audio/eac3-joc", "audio/ac4", "audio/3gpp", "audio/amr-wb", "audio/amr",
    "audio/x-ms-wma", "audio/vnd.dts", "audio/vnd.dts.hd",
)

/**
 * The bit depth of an audio track from the PCM encoding ExoPlayer reports for it: 16, 24 or 32 (32-bit
 * integer or float), or 8. Null for a lossy codec, which has no bit depth of its own, and when the
 * encoding is not a PCM one or is not reported.
 */
internal fun bitDepthOf(pcmEncoding: Int, sampleMimeType: String?): Int? {
    val mime = sampleMimeType?.trim()?.lowercase()
    if (mime != null && mime in LOSSY_AUDIO_MIMES) return null
    return when (pcmEncoding) {
        C.ENCODING_PCM_8BIT -> 8
        C.ENCODING_PCM_16BIT, C.ENCODING_PCM_16BIT_BIG_ENDIAN -> 16
        C.ENCODING_PCM_24BIT -> 24
        C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> 32
        else -> null
    }
}

private val LOOPBACK_HOSTS =setOf("127.0.0.1", "localhost", "::1", "[::1]")

private data class PreferredOutput(val name: String?, val type: MusicOutputType)

/** The output Android is most likely routing to: HDMI first, then USB, wired, dock, Bluetooth. */
private fun preferredOutput(audio: AudioManager): PreferredOutput? {
    val best = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        .filter { it.isSink }
        .map { it to outputTypeOf(it.type) }
        .minByOrNull { (_, type) -> OUTPUT_RANK.indexOf(type).let { if (it < 0) OUTPUT_RANK.size else it } }
        ?: return null
    val (device, type) = best
    return PreferredOutput(
        name = device.productName?.toString()?.takeIf { it.isNotBlank() },
        type = type,
    )
}

private val OUTPUT_RANK = listOf(
    MusicOutputType.HDMI,
    MusicOutputType.USB,
    MusicOutputType.WIRED,
    MusicOutputType.DOCK,
    MusicOutputType.BLUETOOTH,
    MusicOutputType.BUILT_IN,
)

private fun outputTypeOf(type: Int): MusicOutputType = when (type) {
    AudioDeviceInfo.TYPE_HDMI, AudioDeviceInfo.TYPE_HDMI_ARC, 29 /* TYPE_HDMI_EARC, API 31 */ -> MusicOutputType.HDMI
    AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_ACCESSORY -> MusicOutputType.USB
    AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET,
    AudioDeviceInfo.TYPE_LINE_ANALOG, AudioDeviceInfo.TYPE_LINE_DIGITAL, AudioDeviceInfo.TYPE_AUX_LINE -> MusicOutputType.WIRED
    AudioDeviceInfo.TYPE_DOCK, 31 /* TYPE_DOCK_ANALOG, API 34 */ -> MusicOutputType.DOCK
    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
    26 /* TYPE_BLE_HEADSET, API 31 */, 27 /* TYPE_BLE_SPEAKER, API 31 */ -> MusicOutputType.BLUETOOTH
    AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> MusicOutputType.BUILT_IN
    else -> MusicOutputType.OTHER
}

private fun containerOf(mime: String?, codec: String?): MusicStreamContainer? {
    when (mime) {
        "application/dash+xml" -> return MusicStreamContainer.DASH
        "application/x-mpegurl", "application/vnd.apple.mpegurl" -> return MusicStreamContainer.HLS
        "audio/mp4", "audio/m4a", "audio/aac", "video/mp4" -> return MusicStreamContainer.MP4
        "audio/webm", "video/webm" -> return MusicStreamContainer.WEBM
        "audio/flac", "audio/x-flac" -> return MusicStreamContainer.FLAC
        "audio/wav", "audio/x-wav", "audio/wave" -> return MusicStreamContainer.WAV
        "audio/mpeg", "audio/mp3" -> return MusicStreamContainer.MP3
        "audio/ogg", "audio/opus" -> return MusicStreamContainer.OGG
    }
    val raw = codec?.lowercase() ?: return null
    return when {
        raw.startsWith("flac") -> MusicStreamContainer.FLAC
        raw.startsWith("mp4a") -> MusicStreamContainer.MP4
        raw == "mp3" -> MusicStreamContainer.MP3
        else -> null
    }
}

/** A short name for the codec string the player reports, such as "mp4a.40.2" to "AAC". */
private fun friendlyCodec(codec: String?): String? {
    val raw = codec?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
    return when {
        raw.startsWith("mp4a.40") || raw.startsWith("mp4a-latm") || raw == "aac" -> "AAC"
        raw.startsWith("mp4a.6b") || raw.startsWith("mp4a.69") || raw == "mp3" -> "MP3"
        raw.startsWith("mp4a") -> "MP4 audio"
        raw.startsWith("opus") -> "Opus"
        raw.startsWith("vorbis") -> "Vorbis"
        raw.startsWith("flac") -> "FLAC"
        raw.startsWith("alac") -> "ALAC"
        raw.startsWith("ac-3") -> "Dolby Digital"
        raw.startsWith("ec-3") -> "Dolby Digital Plus"
        raw.startsWith("pcm") -> "PCM"
        else -> raw
    }
}

/** Lossless only when the codec or the container says so; null when neither is known. */
private fun losslessOf(codec: String?, mime: String?): Boolean? {
    if (mime != null && mime in LOSSLESS_MIMES) return true
    val raw = codec?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
    return raw.startsWith("flac") || raw.startsWith("alac") || raw.startsWith("pcm") ||
        raw == "wav" || raw == "aiff"
}

private val LOSSLESS_MIMES = setOf(
    "audio/flac", "audio/x-flac", "audio/wav", "audio/x-wav", "audio/alac", "audio/aiff"
)
