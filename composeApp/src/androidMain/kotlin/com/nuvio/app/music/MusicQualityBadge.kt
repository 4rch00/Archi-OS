package com.nuvio.app.music

/**
 * The quality word on the Now Playing badge. [LOSSLESS] is lossless at CD quality or below, [HI_RES] is lossless
 * above 16 bit or above 44.1 kHz, and [HIGH] and [STANDARD] split lossy streams at about 128 kbps.
 */
enum class MusicQualityBadge { LOSSLESS, HI_RES, HIGH, STANDARD }

/** Lossy streams at or above this bitrate read as HIGH; a stream a little under 128 kbps still counts. */
private const val HIGH_LOSSY_KBPS = 120

/** Lossless audio above this sample rate is HI-RES. */
private const val CD_SAMPLE_RATE_HZ = 44_100

/** Above this bit depth, lossless audio is HI-RES. */
private const val CD_BIT_DEPTH = 16

private val LOSSLESS_MIMES = setOf(
    "audio/flac", "audio/x-flac", "audio/wav", "audio/x-wav", "audio/alac", "audio/aiff", "audio/x-aiff",
)

/**
 * The badge for the stream the player is playing. Pure, so it can be tested.
 *
 * [codec] is the codec or mime string the player reports; "flac", "alac", "pcm" and the lossless mimes count as
 * lossless, and a lossy codec is judged by [bitrateKbps] alone. [sampleRateHz] and [bitDepth] are the PCM format
 * when it is known, and [isLossless] marks a source that is lossless whatever its codec string says (such as a
 * lossless catalogue). Returns null when the quality cannot be told: no codec and no lossless flag, or a lossy
 * stream with no bitrate.
 */
internal fun musicQualityBadge(
    codec: String?,
    bitrateKbps: Int?,
    sampleRateHz: Int?,
    bitDepth: Int?,
    isLossless: Boolean,
): MusicQualityBadge? {
    val raw = codec?.substringBefore(';')?.trim()?.lowercase().orEmpty()
    if (isLossless || isLosslessCodec(raw)) {
        val hiRes = (bitDepth ?: 0) > CD_BIT_DEPTH || (sampleRateHz ?: 0) > CD_SAMPLE_RATE_HZ
        return if (hiRes) MusicQualityBadge.HI_RES else MusicQualityBadge.LOSSLESS
    }
    if (raw.isEmpty()) return null
    val kbps = bitrateKbps?.takeIf { it > 0 } ?: return null
    return if (kbps >= HIGH_LOSSY_KBPS) MusicQualityBadge.HIGH else MusicQualityBadge.STANDARD
}

private fun isLosslessCodec(raw: String): Boolean =
    raw in LOSSLESS_MIMES ||
        raw.startsWith("flac") ||
        raw.startsWith("alac") ||
        raw.startsWith("pcm")
