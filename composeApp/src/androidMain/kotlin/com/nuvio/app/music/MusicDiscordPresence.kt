package com.nuvio.app.music

import com.nuvio.app.features.discord.DiscordPlaybackInfo
import com.nuvio.app.features.discord.DiscordRpcConfig
import com.nuvio.app.features.discord.DiscordRpcRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Hands the song Music is playing to Nuvio's own Discord Rich Presence.
 *
 * Nothing new signs in here: the login, the on/off switch, the status and the private-viewing rule all
 * belong to the existing Discord settings page, and the repository decides whether anything is shown.
 * Music only says what is playing, and clears it when there is no song.
 */
internal object MusicDiscordPresence {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var started = false

    @Synchronized
    fun start() {
        if (started) return
        started = true
        scope.launch {
            MusicPlayer.state
                .map { state -> state.toDiscordInfo() }
                // the repository already ignores a position that just advanced, so this only drops exact repeats
                .distinctUntilChanged { old, new -> old == new }
                .collect { info ->
                    if (info == null) {
                        if (active) DiscordRpcRepository.clearPlayback()
                        active = false
                    } else {
                        active = true
                        DiscordRpcRepository.updatePlayback(info)
                    }
                }
        }
    }

    @Volatile
    private var active = false

    private fun MusicPlayer.State.toDiscordInfo(): DiscordPlaybackInfo? {
        val current = song ?: return null
        if (current.title.isBlank()) return null
        return DiscordPlaybackInfo(
            title = current.title,
            subtitle = current.artist.withoutChannelHandles().takeIf { it.isNotBlank() },
            artworkUrl = discordArtwork(current.videoId, current.thumbnailUrl),
            isPlaying = isPlaying,
            isLoading = isBuffering,
            positionMs = positionMs,
            durationMs = durationMs,
            isMusic = true,
        )
    }
}

/** An artwork link Discord's image service accepts: short, and without a query string. */
internal fun discordArtwork(videoId: String, thumbnailUrl: String?): String? {
    val own = thumbnailUrl?.trim()?.takeIf {
        it.startsWith("http") && it.length <= DiscordRpcConfig.MAX_ARTWORK_URL_LENGTH && '?' !in it
    }
    if (own != null) return own
    val id = videoId.trim().takeIf { it.length == 11 } ?: return null
    return "https://i.ytimg.com/vi/$id/hqdefault.jpg"
}
