package com.nuvio.app.youtube

import com.nuvio.app.core.youtube.YtAudioTrack
import com.nuvio.app.core.youtube.YtPlaybackUrls
import com.nuvio.app.core.youtube.YtStreamFormat

/**
 * Builds the phone-generated DASH manifest OneTube hands to a Cast device (DLNA TV or Chromecast)
 * for a YouTube video.
 *
 * YouTube serves picture and sound as separate adaptive streams. The watch screen resolves
 * [YtPlaybackUrls] for the phone and keeps every adaptive format in [YtPlaybackUrls.formats];
 * from those this picks the pair Cast devices play best and writes a small static MPD:
 *
 *  - picture: H.264 (`avc1`) in MP4, highest height up to the target (at most 1080p); other
 *    codecs are only used when the video has no H.264 at all;
 *  - sound: the best audio-only format of the chosen audio track (the default/original track when
 *    none is selected), preferring AAC (`mp4a`) in MP4; its language tags the audio set;
 *  - one `AdaptationSet` per stream with a single `Representation` whose `<BaseURL>` is the full
 *    direct stream URL (XML-escaped), plus a `Role value="main"` on the sound set.
 *
 * The shape matches what iOS `castFriendlyRelayManifest` (and Android's `CastRelay.castFriendly`)
 * expects: namespace-less child elements under `<MPD xmlns=...>`, `contentType`/`mimeType` on the
 * sets, `codecs`/`height` on the picture representation, `Role` + `lang` on the sound set, and
 * `<BaseURL>` text holding the `http(s)` URL that gets rewritten to the Wi-Fi relay.
 */
object OneTubeCastManifest {
    /** Highest picture height a Cast device is asked to play (the cast-friendly filter's limit). */
    const val MAX_CAST_HEIGHT = 1080

    /** The built manifest plus the formats it was built from (handy for logs and diagnostics). */
    data class Built(
        val mpd: ByteArray,
        val video: YtStreamFormat,
        val audio: YtStreamFormat,
        val audioTrack: YtAudioTrack?,
        val durationSeconds: Long,
        val language: String?,
    )

    /**
     * Builds a cast-friendly DASH manifest for [urls], or null when there is no usable adaptive
     * picture+sound pair (HLS-only live streams, progressive-only videos, ciphered/blank URLs or
     * an unknown duration). [audioTrackId] picks the sound track the same way playback does: an
     * explicit track id, else the default/original track, else the first listed track.
     * [maxHeight] is the preferred picture height (clamped to 1..[MAX_CAST_HEIGHT]); when the video
     * has no H.264 format at or below it, the best H.264 format up to 1080p is used instead.
     */
    fun build(
        urls: YtPlaybackUrls,
        audioTrackId: String? = null,
        maxHeight: Int = MAX_CAST_HEIGHT,
    ): Built? {
        val video = selectVideoFormat(urls, maxHeight) ?: return null
        val videoUrl = video.url?.takeIf { it.isNotBlank() } ?: return null
        val (audio, track) = selectAudioFormat(urls, audioTrackId) ?: return null
        val audioUrl = audio.url?.takeIf { it.isNotBlank() } ?: return null
        val durationSeconds = resolveDurationSeconds(urls, video, audio) ?: return null
        val language = track?.language?.takeIf { it.isNotBlank() }
            ?: audio.audioTrackLanguage?.takeIf { it.isNotBlank() }
        val mpd = buildMpd(
            video = video,
            videoUrl = videoUrl,
            audio = audio,
            audioUrl = audioUrl,
            language = language,
            durationSeconds = durationSeconds,
        )
        return Built(
            mpd = mpd.encodeToByteArray(),
            video = video,
            audio = audio,
            audioTrack = track,
            durationSeconds = durationSeconds,
            language = language,
        )
    }

    private fun selectVideoFormat(urls: YtPlaybackUrls, maxHeight: Int): YtStreamFormat? {
        val limit = if (maxHeight <= 0) MAX_CAST_HEIGHT else maxHeight.coerceAtMost(MAX_CAST_HEIGHT)
        val candidates = urls.formats.filter { it.isVideoOnly && !it.url.isNullOrBlank() && !it.hasCipher }
        if (candidates.isEmpty()) return null

        // Cast devices all play H.264 in MP4 up to 1080p: keep that the first choice.
        val h264Mp4 = candidates.filter { it.isCastH264() && (it.height ?: 0) in 1..MAX_CAST_HEIGHT }
        if (h264Mp4.isNotEmpty()) {
            val withinLimit = h264Mp4.filter { (it.height ?: 0) <= limit }
            val pool = withinLimit.ifEmpty { h264Mp4 }
            return pool.maxWithOrNull(
                compareBy<YtStreamFormat> { it.height ?: 0 }
                    .thenBy { it.bitrate }
                    .thenBy { it.averageBitrate ?: 0 },
            )
        }
        // No H.264 in MP4: keep the best video-only format (MP4 first, then the tallest, highest
        // bitrate); some devices still decode AV1/VP9, and the relay keeps it because the manifest
        // has no H.264 to narrow down to.
        val withinLimit = candidates.filter { (it.height ?: 0) in 1..limit }
        val upToCastHeight = candidates.filter { (it.height ?: 0) in 1..MAX_CAST_HEIGHT }
        val pool = withinLimit.ifEmpty { upToCastHeight }.ifEmpty { candidates }
        return pool.minWithOrNull(
            compareBy<YtStreamFormat> { it.castVideoRank() }
                .thenByDescending { it.height ?: 0 }
                .thenByDescending { it.bitrate },
        )
    }

    private fun selectAudioFormat(
        urls: YtPlaybackUrls,
        audioTrackId: String?,
    ): Pair<YtStreamFormat, YtAudioTrack?>? {
        val tracks = urls.audioTracks
        if (tracks.isNotEmpty()) {
            val track = urls.audioTrackFor(audioTrackId)
            if (track != null) {
                // The track's chosen stream is already the best playable audio of that track
                // (AAC MP4 first, highest bitrate).
                val stream = track.stream
                if (stream.isAudioOnly && !stream.hasCipher && !stream.url.isNullOrBlank()) {
                    return stream to track
                }
                val playableUrl = track.playableUrl
                if (!playableUrl.isNullOrBlank()) {
                    val matching = urls.formats.filter {
                        it.isAudioOnly && !it.hasCipher && !it.url.isNullOrBlank() && it.belongsToTrack(track)
                    }
                    pickAudio(matching)?.let { return it to track }
                    if (stream.isAudioOnly) return stream.copy(url = playableUrl) to track
                }
            }
        }
        val formats = urls.formats.filter { it.isAudioOnly && !it.hasCipher && !it.url.isNullOrBlank() }
        val preferredUrl = urls.audioUrl?.takeIf { it.isNotBlank() }
        if (preferredUrl != null) {
            formats.firstOrNull { it.url == preferredUrl }?.let { return it to null }
        }
        val best = pickAudio(formats) ?: return null
        return best to null
    }

    /** Best AAC-in-MP4 audio format, else MP4 audio, else the highest bitrate. */
    private fun pickAudio(formats: List<YtStreamFormat>): YtStreamFormat? {
        if (formats.isEmpty()) return null
        val aacMp4 = formats.filter {
            it.mimeBase.equals("audio/mp4", ignoreCase = true) &&
                it.codecs?.contains("mp4a", ignoreCase = true) == true
        }
        if (aacMp4.isNotEmpty()) return aacMp4.maxByOrNull { it.bitrate }
        val mp4 = formats.filter { it.mimeBase.equals("audio/mp4", ignoreCase = true) }
        if (mp4.isNotEmpty()) return mp4.maxByOrNull { it.bitrate }
        return formats.maxByOrNull { it.bitrate }
    }

    private fun resolveDurationSeconds(
        urls: YtPlaybackUrls,
        video: YtStreamFormat,
        audio: YtStreamFormat,
    ): Long? {
        urls.lengthSeconds?.takeIf { it > 0L }?.let { return it }
        val approxMs = listOfNotNull(video.approxDurationMs, audio.approxDurationMs)
            .filter { it > 0L }
            .maxOrNull()
            ?: return null
        return ((approxMs + 999L) / 1000L).takeIf { it > 0L }
    }

    private fun buildMpd(
        video: YtStreamFormat,
        videoUrl: String,
        audio: YtStreamFormat,
        audioUrl: String,
        language: String?,
        durationSeconds: Long,
    ): String {
        val videoMime = video.mimeBase.ifBlank { "video/mp4" }
        val audioMime = audio.mimeBase.ifBlank { "audio/mp4" }
        val videoCodecs = video.codecs?.trim().orEmpty()
        val audioCodecs = audio.codecs?.trim().orEmpty()
        val videoId = if (video.itag > 0) video.itag.toString() else "video"
        val audioId = if (audio.itag > 0) audio.itag.toString() else "audio"
        val duration = "PT${durationSeconds}S"
        return buildString {
            append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"no\"?>")
            append("<MPD xmlns=\"urn:mpeg:dash:schema:mpd:2011\"")
            append(" type=\"static\"")
            append(" profiles=\"urn:mpeg:dash:profile:isoff-live:2011\"")
            append(" minBufferTime=\"PT1.5S\"")
            append(" mediaPresentationDuration=\"$duration\">")
            append("<Period id=\"0\" start=\"PT0S\" duration=\"$duration\">")

            append("<AdaptationSet id=\"0\" contentType=\"video\"")
            append(" mimeType=\"${xmlAttr(videoMime)}\"")
            append(" startWithSAP=\"1\" segmentAlignment=\"true\" subsegmentAlignment=\"true\"")
            video.width?.takeIf { it > 0 }?.let { append(" maxWidth=\"$it\"") }
            video.height?.takeIf { it > 0 }?.let { append(" maxHeight=\"$it\"") }
            append(">")
            append("<Representation id=\"${xmlAttr(videoId)}\"")
            if (videoCodecs.isNotEmpty()) append(" codecs=\"${xmlAttr(videoCodecs)}\"")
            append(" bandwidth=\"${video.bandwidth()}\"")
            video.width?.takeIf { it > 0 }?.let { append(" width=\"$it\"") }
            video.height?.takeIf { it > 0 }?.let { append(" height=\"$it\"") }
            video.fps?.takeIf { it > 0 }?.let { append(" frameRate=\"$it\"") }
            append(" startWithSAP=\"1\">")
            append("<BaseURL>${xmlText(videoUrl)}</BaseURL>")
            append("</Representation>")
            append("</AdaptationSet>")

            append("<AdaptationSet id=\"1\" contentType=\"audio\"")
            append(" mimeType=\"${xmlAttr(audioMime)}\"")
            if (!language.isNullOrBlank()) append(" lang=\"${xmlAttr(language)}\"")
            append(" startWithSAP=\"1\" segmentAlignment=\"true\" subsegmentAlignment=\"true\">")
            append("<Role schemeIdUri=\"urn:mpeg:dash:role:2011\" value=\"main\"/>")
            append("<Representation id=\"${xmlAttr(audioId)}\"")
            if (audioCodecs.isNotEmpty()) append(" codecs=\"${xmlAttr(audioCodecs)}\"")
            append(" bandwidth=\"${audio.bandwidth()}\"")
            audio.audioSampleRate?.takeIf { it > 0 }?.let { append(" audioSamplingRate=\"$it\"") }
            append(" startWithSAP=\"1\">")
            audio.audioChannels?.takeIf { it > 0 }?.let { channels ->
                append("<AudioChannelConfiguration")
                append(" schemeIdUri=\"urn:mpeg:dash:23003:3:audio_channel_configuration:2011\"")
                append(" value=\"$channels\"/>")
            }
            append("<BaseURL>${xmlText(audioUrl)}</BaseURL>")
            append("</Representation>")
            append("</AdaptationSet>")

            append("</Period>")
            append("</MPD>")
        }
    }

    private fun YtStreamFormat.isCastH264(): Boolean =
        mimeBase.equals("video/mp4", ignoreCase = true) &&
            codecs?.trim()?.startsWith("avc1", ignoreCase = true) == true

    /** 0 = MP4 H.264, 1 = other MP4 codecs, 2 = other containers. */
    private fun YtStreamFormat.castVideoRank(): Int {
        val isMp4 = mimeBase.equals("video/mp4", ignoreCase = true)
        return when {
            isMp4 && isCastH264() -> 0
            isMp4 -> 1
            else -> 2
        }
    }

    private fun YtStreamFormat.belongsToTrack(track: YtAudioTrack): Boolean {
        val id = audioTrackId?.trim()?.takeIf { it.isNotEmpty() }
        if (id != null) return id == track.id
        val name = audioTrackName?.trim()?.takeIf { it.isNotEmpty() }
        return name != null && name == track.name
    }

    private fun YtStreamFormat.bandwidth(): Int =
        bitrate.takeIf { it > 0 } ?: averageBitrate?.takeIf { it > 0 } ?: 1

    private fun xmlText(value: String): String = buildString(value.length + 16) {
        for (ch in value) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                else -> append(ch)
            }
        }
    }

    private fun xmlAttr(value: String): String = buildString(value.length + 16) {
        for (ch in value) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> append(ch)
            }
        }
    }
}
