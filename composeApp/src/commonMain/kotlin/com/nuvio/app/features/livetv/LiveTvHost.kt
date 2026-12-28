package com.nuvio.app.features.livetv

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** What the Live TV page hands back when you pick a channel. */
data class LiveTvPlayRequest(
    val url: String,
    val title: String,
    val poster: String?,
    val channelKey: String,
    val headers: Map<String, String> = emptyMap(),
    val subtitle: String? = null,
    /** A programme replayed from the provider's archive: it has a length, unlike a live channel. */
    val catchup: Boolean = false,
    /** Start this far in (a buffer being rewound), in milliseconds. */
    val startPositionMs: Long? = null,
    /** Add-on-backed Live TV channels resolve a fresh stream when opened. */
    val addonManifestUrl: String? = null,
    val addonId: String? = null,
    val addonChannelId: String? = null,
    /** The type the add-on lists the channel's catalog under ("tv", "sport"…): its stream is asked for under it. */
    val addonChannelType: String? = null,
    val addonName: String? = null,
    val addonLogo: String? = null,
    /** Provider On Demand content: it has a length and chapters, unlike a live channel. */
    val vod: Boolean = false,
    /** The series this episode belongs to, so the player can offer the next one. */
    val vodSeriesTitle: String? = null,
    val vodSeriesPoster: String? = null,
    val vodSeason: Int? = null,
    val vodEpisode: Int? = null,
    val vodEpisodeCount: Int = 0,
    /** The episode's own name, separate from the composed playback title. */
    val vodEpisodeTitle: String? = null,
    val vodNext: VodNextEpisode? = null,
    /** Every further episode after [vodNext], so playback can continue past two. */
    val vodFollowing: List<VodNextEpisode> = emptyList(),
    /** Subtitles to offer with this playback (a series channel's episode streams), if any. */
    val externalSubtitles: List<com.nuvio.app.features.streams.StreamSubtitle> = emptyList(),
)

/** The next episode of a provider series, so the player can continue the run. */
data class VodNextEpisode(
    val url: String,
    val title: String,
    val poster: String?,
    val season: Int,
    val episode: Int,
    val episodeCount: Int,
)

/**
 * Live TV lives in Android-only code (playlists, the guide database). The Android app sets [screen]
 * at start-up; on other platforms it stays empty and the tab is not shown.
 */
/** Set by the player while a channel is on: the channel buttons, and what's on now. */
class LiveTvPlayerAction(
    val onPrevious: () -> Unit,
    val onNext: () -> Unit,
    val nowPlaying: String?,
    val onChannels: (() -> Unit)? = null,
    val onSleep: (() -> Unit)? = null,
    val onRewind: (() -> Unit)? = null,
    /** Ends the channel and leaves the player. */
    val onStop: (() -> Unit)? = null,
)

/** "Go live" while watching behind live (a paused channel's buffer); null otherwise. */
val LocalLiveTvGoLive = androidx.compose.runtime.compositionLocalOf<(() -> Unit)?> { null }

val LocalLiveTvPlayerAction = androidx.compose.runtime.compositionLocalOf<LiveTvPlayerAction?> { null }

object LiveTvHost {
    /** Replaces the player with another channel. Set by the app shell, which owns navigation. */
    var openChannel: ((LiveTvPlayRequest) -> Unit)? = null

    /** Goes to the channel [delta] steps from [channelKey] in your list (1 next, -1 previous). */
    var zap: ((channelKey: String, delta: Int) -> Unit)? = null

    /**
     * Turns a series-channel request (its placeholder link) into the episode on now. Returns the
     * request unchanged for ordinary channels, or null when it cannot play (the hook shows why).
     * Set on Android, where the series schedules live.
     */
    var seriesResolve: (suspend (LiveTvPlayRequest) -> LiveTvPlayRequest?)? = null

    /** Whether [item] already runs as a series (24/7) channel, for the details page button. */
    var seriesChannelActive: ((com.nuvio.app.features.home.MetaPreview, String?) -> Boolean)? = null

    /** Adds/removes [item] as a series (24/7) channel. Set on Android. */
    var seriesChannelToggle: ((com.nuvio.app.features.home.MetaPreview, String?, String?) -> Unit)? = null

    /**
     * Opens the "add to a 24/7 channel" card for [item] (the host fetches its full meta), then
     * calls [onDone]. Set on Android, where the channel definitions and schedules live.
     */
    var addToChannelDialog: (@Composable (item: com.nuvio.app.features.home.MetaPreview, imdbId: String?, poster: String?, onDone: () -> Unit) -> Unit)? = null

    /** The programme on now for a channel, from the guide; null when there is none. */
    var nowPlaying: (@Composable (channelKey: String) -> String?)? = null

    /** The Live TV settings page, drawn inside Nuvio's settings. */
    var settingsContent: (@Composable () -> Unit)? = null

    /** The channel list shown over the video, to switch channels without leaving it. */
    var channelPanel: (@Composable (currentKey: String, onDismiss: () -> Unit) -> Unit)? = null

    /**
     * Pause pressed (playing = true) or play pressed (false) on a live channel. Returns true when it
     * dealt with it itself (play switched to the pause buffer), so the player shouldn't toggle.
     */
    var timeshiftToggle: ((channelKey: String, playing: Boolean) -> Boolean)? = null

    /** Closes the player (the sleep timer, at the end). */
    var closePlayer: (() -> Unit)? = null

    /** Opens the sleep timer's question. */
    var askSleep: (() -> Unit)? = null

    /** Rewinds the live channel by a little, from a running buffer. Returns false when there's none. */
    var rewind: ((channelKey: String) -> Boolean)? = null

    /** True when a running buffer is there to rewind in ("Rewind anytime" is on). */
    var rewindAvailable: (() -> Boolean)? = null

    /** What sits over the live picture: the clock, the sleep timer. */
    var playerExtras: (@Composable (channelKey: String) -> Unit)? = null

    /** Leaves the pause buffer for the live channel again. */
    var goLive: ((bufferKey: String) -> Unit)? = null

    /** Your On Demand providers' copies of a movie or episode, for Nuvio's stream list. Set on Android. */
    var onDemandStreams: (suspend (type: String, tmdbId: String?, title: String, year: Int?, season: Int?, episode: Int?) -> List<OnDemandStream>)? = null

    /** Opens a channel or movie from Search or Home (pushes the player). Set by the app shell. */
    var playFromBrowse: ((LiveTvPlayRequest) -> Unit)? = null

    /** Live TV and On Demand matches under the search box. */
    var searchSection: (@Composable (query: String, onPlay: (LiveTvPlayRequest) -> Unit) -> Unit)? = null

    /** The row of recent and favorite channels on Home. */
    var homeRow: (@Composable (onPlay: (LiveTvPlayRequest) -> Unit) -> Unit)? = null

    /** Whether [homeRow] is wanted, for the profile in use. */
    var homeRowSwitch: (@Composable () -> LiveTvBell)? = null

    /** New episodes of your shows on Home; picking one opens the show. */
    var homeEpisodes: (@Composable (onOpenShow: (imdb: String, name: String, image: String?) -> Unit) -> Unit)? = null

    /** Drawn over the whole app: game reminders and the switch to a game. */
    var appOverlay: (@Composable () -> Unit)? = null

    /** Whether On Demand can offer streams (a provider is set up), so Play isn't shown as unavailable. */
    var onDemandReady: (() -> Boolean)? = null

    /** The bell on a show's page: on = it's on your Calendar (with new-episode cards on Home). */
    var calendarBell: (@Composable (imdb: String, name: String) -> LiveTvBell)? = null

    var screen: (@Composable (modifier: Modifier, onPlay: (LiveTvPlayRequest) -> Unit) -> Unit)? = null
    val available: Boolean get() = screen != null
}

/** Content Nuvio keeps out of Continue Watching, the library, history and Trakt: it has its own place elsewhere. */
fun isUntrackedContent(type: String?): Boolean =
    type.equals("youtube", ignoreCase = true) || type?.startsWith("livetv", ignoreCase = true) == true

/** One playable copy of a title from an On Demand provider. */
data class OnDemandStream(
    val label: String,
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val detail: String? = null,
)

/** Something that is on or off (the Calendar bell of a show, the channels on Home), and a way to flip it. */
class LiveTvBell(val on: Boolean, val toggle: () -> Unit)
