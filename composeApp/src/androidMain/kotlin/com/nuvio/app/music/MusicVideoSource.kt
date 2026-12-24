package com.nuvio.app.music

import androidx.media3.common.MediaItem
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource

/** How long a video may take to show its first picture before the usual lookup takes over. */
internal const val MusicVideoFirstFrameMs = 15_000L

/**
 * A music video's stream as InnertubeX hands it over. [url] is the whole stream, or the picture alone when [audioUrl]
 * carries the sound as its own track. [height] is the picture's height in pixels, when known.
 */
internal data class MusicVideoStream(
    val videoId: String,
    val url: String,
    val audioUrl: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val height: Int? = null,
)

/** The way the player has to be handed a [MusicVideoStream]. */
internal enum class MusicVideoSourceKind { SEPARATE_TRACKS, HLS, PROGRESSIVE }

/** True for a plain web address, the only kind of link the player can read here. */
internal fun musicVideoUrlPlayable(url: String?): Boolean = url != null && url.startsWith("http", ignoreCase = true)

/** True for an HLS manifest. */
internal fun musicVideoIsHls(url: String): Boolean = url.contains(".m3u8", ignoreCase = true)

/**
 * The way to play [stream], or null when the player can't read it: a link that isn't a plain web address, or an HLS
 * manifest that comes with a separate sound track (the two can't be joined into one source).
 */
internal fun musicVideoSourceKind(stream: MusicVideoStream): MusicVideoSourceKind? {
    if (!musicVideoUrlPlayable(stream.url)) return null
    val audio = stream.audioUrl
    return when {
        audio != null -> when {
            !musicVideoUrlPlayable(audio) -> null
            musicVideoIsHls(stream.url) -> null
            else -> MusicVideoSourceKind.SEPARATE_TRACKS
        }
        musicVideoIsHls(stream.url) -> MusicVideoSourceKind.HLS
        else -> MusicVideoSourceKind.PROGRESSIVE
    }
}

/** The HTTP source for a stream: [headers] go on every request, and [userAgent] is used for the rest. */
internal fun musicVideoHttpFactory(headers: Map<String, String>, userAgent: String): DefaultHttpDataSource.Factory =
    DefaultHttpDataSource.Factory()
        .setDefaultRequestProperties(headers)
        .setUserAgent(userAgent)

/**
 * The ExoPlayer source for [stream]: the picture and sound joined when they come as two tracks, an HLS source for a
 * manifest, and the default source for a single file. Null when [musicVideoSourceKind] finds the stream unplayable.
 */
internal fun musicVideoMediaSource(stream: MusicVideoStream, http: DataSource.Factory): MediaSource? {
    val kind = musicVideoSourceKind(stream) ?: return null
    return when (kind) {
        MusicVideoSourceKind.SEPARATE_TRACKS -> {
            val audio = checkNotNull(stream.audioUrl)
            MergingMediaSource(
                ProgressiveMediaSource.Factory(http).createMediaSource(MediaItem.fromUri(stream.url)),
                ProgressiveMediaSource.Factory(http).createMediaSource(MediaItem.fromUri(audio)),
            )
        }
        MusicVideoSourceKind.HLS -> HlsMediaSource.Factory(http).createMediaSource(MediaItem.fromUri(stream.url))
        MusicVideoSourceKind.PROGRESSIVE -> DefaultMediaSourceFactory(http).createMediaSource(MediaItem.fromUri(stream.url))
    }
}
