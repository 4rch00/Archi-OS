package com.nuvio.tv.ui.screens.player

import androidx.lifecycle.SavedStateHandle
import com.nuvio.tv.domain.model.toStreamClearKeys
import org.json.JSONArray
import java.net.URLDecoder

internal data class PlayerNavigationArgs(
    val streamUrl: String,
    val title: String,
    val streamName: String?,
    val year: String?,
    val headersJson: String?,
    val contentId: String?,
    val contentType: String?,
    val contentName: String?,
    val poster: String?,
    val backdrop: String?,
    val logo: String?,
    val videoId: String?,
    val initialSeason: Int?,
    val initialEpisode: Int?,
    val initialEpisodeTitle: String?,
    val bingeGroup: String?,
    val filename: String?,
    val videoHash: String?,
    val videoSize: Long?,
    val startFromBeginning: Boolean,
    val addonName: String?,
    val addonLogo: String?,
    val streamDescription: String?,
    val infoHash: String?,
    val fileIdx: Int?,
    val sourcesJson: String?,
    val contentLanguage: String?,
    val cloudSessionToken: String?,
    val rememberedAudioLanguage: String?,
    val rememberedAudioName: String?,
    val launchStartedAtMs: Long?,
    val profileId: Int?,
    val audioDelayMs: Int? = null,
    val audioDelayLanguage: String? = null,
    val audioSlaveUrl: String? = null,
    val youtubeLive: Boolean = false,
    val fromLinkCache: Boolean = false,
    /** A saved download playing from disk. Only then is the engine chosen by file type. */
    val localDownload: Boolean = false,
    /** The source was picked by auto source selection (or reused from the link cache). */
    val autoPlayNav: Boolean = false,
    val streamType: String? = null,
    val clearKeys: String? = null
) {
    val torrentTrackers: List<String>
        get() {
            val json = sourcesJson ?: return emptyList()
            return try {
                val arr = JSONArray(json)
                (0 until arr.length())
                    .mapNotNull { arr.optString(it) }
                    .filter { it.startsWith("tracker:") }
                    .map { it.removePrefix("tracker:") }
            } catch (_: Exception) {
                emptyList()
            }
        }

    companion object {
        fun from(savedStateHandle: SavedStateHandle): PlayerNavigationArgs {
            fun decodedOrNull(key: String): String? {
                val value = savedStateHandle.get<String>(key) ?: return null
                if (value.isEmpty()) return null
                // Stream metadata occasionally contains stray `%` or malformed escapes
                // Fall back to the raw value rather
                // than crashing the player on launch.
                return runCatching { URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)
            }

            return PlayerNavigationArgs(
                // A local file arrives as a bare path (see Screen.Player.createRoute): a file://
                // URI cannot survive a nav argument, because the router percent-decodes it and a
                // %20 in a saved filename becomes a literal space. The scheme is put back here,
                // once, so everything downstream only ever sees a real URI.
                streamUrl = (savedStateHandle.get<String>("streamUrl") ?: "").let { raw ->
                    if (savedStateHandle.get<String>("fileLocal")?.toBooleanStrictOrNull() == true &&
                        raw.isNotEmpty() && !raw.startsWith("file://", ignoreCase = true)
                    ) {
                        "file://$raw"
                    } else {
                        raw
                    }
                },
                title = decodedOrNull("title") ?: "",
                streamName = decodedOrNull("streamName"),
                year = decodedOrNull("year"),
                headersJson = decodedOrNull("headers"),
                // NavController already decodes these IDs.
                contentId = savedStateHandle.get<String>("contentId")?.takeIf { it.isNotEmpty() },
                contentType = savedStateHandle.get<String>("contentType")?.takeIf { it.isNotEmpty() },
                contentName = decodedOrNull("contentName"),
                poster = decodedOrNull("poster"),
                backdrop = decodedOrNull("backdrop"),
                logo = decodedOrNull("logo"),
                videoId = savedStateHandle.get<String>("videoId")?.takeIf { it.isNotEmpty() },
                initialSeason = savedStateHandle.get<String>("season")?.toIntOrNull(),
                initialEpisode = savedStateHandle.get<String>("episode")?.toIntOrNull(),
                initialEpisodeTitle = decodedOrNull("episodeTitle"),
                bingeGroup = savedStateHandle.get<String>("bingeGroup")?.takeIf { it.isNotEmpty() },
                filename = decodedOrNull("filename"),
                videoHash = savedStateHandle.get<String>("videoHash")?.takeIf { it.isNotEmpty() },
                videoSize = savedStateHandle.get<String>("videoSize")?.toLongOrNull(),
                startFromBeginning = savedStateHandle.get<String>("startFromBeginning")?.toBooleanStrictOrNull() == true,
                addonName = decodedOrNull("addonName"),
                addonLogo = decodedOrNull("addonLogo"),
                streamDescription = decodedOrNull("streamDescription"),
                infoHash = savedStateHandle.get<String>("infoHash")?.takeIf { it.isNotEmpty() },
                fileIdx = savedStateHandle.get<String>("fileIdx")?.toIntOrNull(),
                sourcesJson = decodedOrNull("sources"),
                contentLanguage = decodedOrNull("contentLanguage"),
                cloudSessionToken = decodedOrNull("cloudSessionToken"),
                rememberedAudioLanguage = decodedOrNull("rememberedAudioLanguage"),
                rememberedAudioName = decodedOrNull("rememberedAudioName"),
                launchStartedAtMs = savedStateHandle.get<String>("launchStartedAtMs")?.toLongOrNull(),
                profileId = savedStateHandle.get<String>("profileId")?.toIntOrNull(),
                audioDelayMs = savedStateHandle.get<String>("audioDelayMs")?.toIntOrNull(),
                audioDelayLanguage = decodedOrNull("audioDelayLanguage"),
                audioSlaveUrl = savedStateHandle.get<String>("audioSlaveUrl")?.takeIf { it.isNotEmpty() },
                youtubeLive = savedStateHandle.get<String>("youtubeLive")?.toBooleanStrictOrNull() == true,
                fromLinkCache = savedStateHandle.get<String>("fromLinkCache")?.toBooleanStrictOrNull() == true,
                localDownload = savedStateHandle.get<String>("localDownload")?.toBooleanStrictOrNull() == true,
                autoPlayNav = savedStateHandle.get<String>("autoPlayNav")?.toBooleanStrictOrNull() == true,
                streamType = decodedOrNull("streamType"),
                // Re-normalized: the route is restored from saved state.
                clearKeys = decodedOrNull("clearKeys").toStreamClearKeys()
            )
        }
    }
}
